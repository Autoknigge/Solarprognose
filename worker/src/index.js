// Cloudflare Worker: Abruf-Server für die App "Solarprognose".
// Hält den Open-Meteo-Schlüssel, nimmt nur geprüfte Parameter an und merkt sich Antworten.
//
// Secrets (nicht im Code):
//   OPEN_METEO_API_KEY  optional: Schlüssel des kostenpflichtigen Open-Meteo-Tarifs. Ohne Schlüssel nutzt der Worker
//                       die kostenlose Schnittstelle (nur nicht-kommerzielle Nutzung, Fair-Use-Grenzen von Open-Meteo)
//   APP_TOKEN           optional, einfacher Zugangscode, den die App im Header X-App-Token mitschickt

const FORECAST_TTL = 1800; // 30 Minuten: Open-Meteo aktualisiert stündlich
const SEARCH_TTL = 86400; // Ortsnamen ändern sich praktisch nie
const YEARLY_TTL = 30 * 86400; // PVGIS-Jahreswerte sind Langzeitmittel und ändern sich kaum
const PRICES_TTL = 600; // Börsenpreise: nach der Veröffentlichung fest, morgige Preise kommen gegen 13 Uhr
const BZN = new Set(["DE-LU", "AT"]);

const JSON_HEADERS = { "content-type": "application/json; charset=utf-8" };

function json(obj, status = 200, extra = {}) {
  return new Response(JSON.stringify(obj), { status, headers: { ...JSON_HEADERS, ...extra } });
}

function num(url, key) {
  const v = url.searchParams.get(key);
  if (v === null || v.trim() === "") return NaN;
  return Number(v);
}

async function cached(ctx, keyUrl, ttl, produce) {
  const cache = caches.default;
  const key = new Request(keyUrl);
  const hit = await cache.match(key);
  if (hit) return hit;
  const body = await produce();
  if (body.error) return body.error;
  const res = new Response(body.text, {
    status: 200,
    headers: { ...JSON_HEADERS, "cache-control": `public, max-age=${ttl}` },
  });
  ctx.waitUntil(cache.put(key, res.clone()));
  return res;
}

async function upstream(url) {
  let r;
  try {
    r = await fetch(url, { headers: { "user-agent": "solarprognose-worker" }, signal: AbortSignal.timeout(12000) });
  } catch (e) {
    return { error: json({ error: "upstream_unreachable" }, 502) };
  }
  if (!r.ok) return { error: json({ error: "upstream_error", status: r.status }, 502) };
  return { text: await r.text() };
}

// Mit Schlüssel: kostenpflichtige Hosts (customer-*), ohne Schlüssel: kostenlose Hosts.
function openMeteo(env, kind, query) {
  const key = env.OPEN_METEO_API_KEY;
  const host = key ? `customer-${kind}` : kind;
  const path = kind === "api" ? "v1/forecast" : "v1/search";
  return `https://${host}.open-meteo.com/${path}?${query}` + (key ? `&apikey=${encodeURIComponent(key)}` : "");
}

async function forecast(url, env, ctx) {
  let lat = num(url, "latitude");
  let lon = num(url, "longitude");
  let tilt = num(url, "tilt");
  let az = num(url, "azimuth");
  if (![lat, lon, tilt, az].every(Number.isFinite)) return json({ error: "bad_params" }, 400);
  if (lat < -90 || lat > 90 || lon < -180 || lon > 180) return json({ error: "bad_coordinates" }, 400);
  if (tilt < 0 || tilt > 90 || az < -180 || az > 180) return json({ error: "bad_angles" }, 400);

  // Auf ca. 1 km runden: gleiche Gegend, gleiche Antwort, weniger Abrufe beim Anbieter
  lat = Math.round(lat * 100) / 100;
  lon = Math.round(lon * 100) / 100;
  tilt = Math.round(tilt);
  az = Math.round(az);

  return cached(ctx, `https://cache.invalid/forecast100/${lat}/${lon}/${tilt}/${az}`, FORECAST_TTL, () => {
    return upstream(
      openMeteo(
        env,
        "api",
        `latitude=${lat}&longitude=${lon}` +
          "&hourly=global_tilted_irradiance,temperature_2m,cloud_cover,precipitation,snowfall,weather_code,wind_gusts_10m,wind_speed_100m,wind_direction_100m,uv_index,sunshine_duration" +
          `&tilt=${tilt}&azimuth=${az}&forecast_days=7&past_days=2&timezone=auto`
      )
    );
  });
}

const PROFILE_LEVELS = [1000, 975, 950, 925, 900, 850, 800, 700, 600, 500, 400, 300, 250, 200, 150];

// Wolkenprofil und Regen: Bewölkung und Höhe je Druckfläche, dazu tiefe/mittlere/hohe Wolken.
async function profile(url, env, ctx) {
  let lat = num(url, "latitude");
  let lon = num(url, "longitude");
  if (![lat, lon].every(Number.isFinite)) return json({ error: "bad_params" }, 400);
  if (lat < -90 || lat > 90 || lon < -180 || lon > 180) return json({ error: "bad_coordinates" }, 400);
  lat = Math.round(lat * 100) / 100;
  lon = Math.round(lon * 100) / 100;
  const vars = [
    "precipitation", "cloud_cover_low", "cloud_cover_mid", "cloud_cover_high",
    ...PROFILE_LEVELS.map((l) => `cloud_cover_${l}hPa`),
    ...PROFILE_LEVELS.map((l) => `geopotential_height_${l}hPa`),
  ].join(",");
  return cached(ctx, `https://cache.invalid/profile/${lat}/${lon}`, FORECAST_TTL, () =>
    upstream(openMeteo(env, "api", `latitude=${lat}&longitude=${lon}&hourly=${vars}&forecast_days=7&timezone=auto`))
  );
}

// Langzeit-Monatserträge je kWp von PVGIS (Europäische Kommission, JRC). Die App rechnet mit der Modulleistung hoch.
async function yearly(url, ctx) {
  let lat = num(url, "latitude");
  let lon = num(url, "longitude");
  let tilt = num(url, "tilt");
  let az = num(url, "azimuth");
  let loss = num(url, "loss");
  if (![lat, lon, tilt, az, loss].every(Number.isFinite)) return json({ error: "bad_params" }, 400);
  if (lat < -90 || lat > 90 || lon < -180 || lon > 180) return json({ error: "bad_coordinates" }, 400);
  if (tilt < 0 || tilt > 90 || az < -180 || az > 180 || loss < 0 || loss > 60) return json({ error: "bad_angles" }, 400);
  lat = Math.round(lat * 100) / 100;
  lon = Math.round(lon * 100) / 100;
  tilt = Math.round(tilt);
  az = Math.round(az);
  loss = Math.round(loss);

  return cached(ctx, `https://cache.invalid/yearly/${lat}/${lon}/${tilt}/${az}/${loss}`, YEARLY_TTL, () =>
    upstream(
      "https://re.jrc.ec.europa.eu/api/v5_3/PVcalc" +
        `?lat=${lat}&lon=${lon}&peakpower=1&loss=${loss}&angle=${tilt}&aspect=${az}&outputformat=json`
    )
  );
}

function berlinDate(offsetDays) {
  const d = new Date(Date.now() + offsetDays * 86400000);
  return new Intl.DateTimeFormat("en-CA", { timeZone: "Europe/Berlin", year: "numeric", month: "2-digit", day: "2-digit" }).format(d);
}

// Börsenstrompreise (Day-Ahead) von Energy-Charts, Fraunhofer ISE. Heute und morgen, falls schon veröffentlicht.
async function prices(url, ctx, env) {
  const bzn = url.searchParams.get("bzn") || "DE-LU";
  if (!BZN.has(bzn)) return json({ error: "bad_zone" }, 400);
  const start = berlinDate(-2);
  const end = berlinDate(2);
  return cached(ctx, `https://cache.invalid/prices6/${bzn}/${start}`, PRICES_TTL, async () => {
    const r = await pricesBase(bzn, start, end, env);
    if (r.error) return r;
    try {
      const d = JSON.parse(r.text);
      if (bzn === "DE-LU" && Array.isArray(d.unix_seconds) && Array.isArray(d.price)) await addAwattar(d, env);
      if (Array.isArray(d.unix_seconds) && !d.unix_seconds.length) return { error: json({ error: "no_data", diag: d.diag }, 502) };
      d.surcharge = surchargeNow();
      return { text: JSON.stringify(d) };
    } catch (e) {
      return r;
    }
  });
}

// Durchschnittliche Aufschläge auf den Börsenpreis für Haushalte (ct/kWh netto), je Kalenderjahr. Ab dem 1. Januar gilt automatisch der Satz des neuen Jahres.
// Ohne Beschaffung, Vertrieb und Marge des Anbieters.
const SURCHARGES = {
  2026: {
    year: 2026,
    netzentgelt: 9.24,
    konzession: 1.666,
    umlagen: 2.946, // Offshore 0,941 + KWKG 0,446 + Aufschlag besondere Netznutzung 1,559
    stromsteuer: 2.05,
    vat: 19,
    source: "BDEW-Strompreisanalyse 08/2026",
  },
  // 2027: Umlagen laut Netzbetreiber-Veröffentlichung (Offshore 1,143 + KWKG 0,451 + besondere Netznutzung 2,027).
  // Stromsteuer für Haushalte 0,1 ct/kWh laut beschlossener Senkung (zunächst bis 31.12.2027). Netzentgelt: Vorjahreswert plus rund 1,9 % (Schätzung), bitte mit der BDEW-Strompreisanalyse 2027 abgleichen.
  2027: {
    year: 2027,
    netzentgelt: 9.42,
    konzession: 1.666,
    umlagen: 3.621,
    stromsteuer: 0.1,
    vat: 19,
    source: "Netzbetreiber-Preisblätter 2027 und Stromsteuer-Senkung; Netzentgelt geschätzt",
  },
};
function surchargeNow() {
  const y = Number(berlinDate(0).slice(0, 4));
  const years = Object.keys(SURCHARGES).map(Number).sort((a, b) => a - b);
  const use = years.filter((k) => k <= y).pop() ?? years[0];
  return SURCHARGES[use];
}

async function pricesBase(bzn, start, end, env) {
  const up = await upstream(`https://api.energy-charts.info/price?bzn=${bzn}&start=${start}&end=${end}`);
  let d;
  let diag = up.error ? "EC: Fehler" : "EC: ok";
  try {
    d = up.error ? { unix_seconds: [], price: [], unit: "EUR/MWh" } : JSON.parse(up.text);
    if (!up.error && !Array.isArray(d.unix_seconds)) return up; // unerwartete Antwort: unverändert durchreichen
    // Energy-Charts liefert für noch unbekannte Stunden teils Zeitstempel mit leerem Preis: hinten abschneiden
    let n = Math.min((d.unix_seconds || []).length, (d.price || []).length);
    while (n > 0 && (d.price[n - 1] === null || d.price[n - 1] === undefined)) n--;
    d.unix_seconds = (d.unix_seconds || []).slice(0, n);
    d.price = (d.price || []).slice(0, n);
    const last = n ? d.unix_seconds[n - 1] : 0;
    const dayOf = (t) => new Intl.DateTimeFormat("en-CA", { timeZone: "Europe/Berlin", year: "numeric", month: "2-digit", day: "2-digit" }).format(new Date(t * 1000));
    diag += n ? ` bis ${dayOf(last)}` : " leer";
    if (last && dayOf(last) >= berlinDate(1)) {
      d.diag = diag;
      return { text: JSON.stringify(d) }; // morgen schon vorhanden
    }
    if (!env || !env.ENTSOE_TOKEN) {
      d.diag = diag + "; ENTSO-E: kein Schlüssel";
      return { text: JSON.stringify(d) };
    }
    const dom = bzn === "AT" ? "10YAT-APG------L" : "10Y1001A1001A82H";
    const ymd = (x) => x.replace(/-/g, "") + "0000";
    const u = `https://web-api.tp.entsoe.eu/api?securityToken=${encodeURIComponent(env.ENTSOE_TOKEN)}&documentType=A44` +
      `&in_Domain=${dom}&out_Domain=${dom}&periodStart=${ymd(berlinDate(-1))}&periodEnd=${ymd(berlinDate(3))}`;
    const r = await fetch(u, { headers: { "user-agent": "solarprognose-worker" } });
    if (!r.ok) {
      d.diag = diag + `; ENTSO-E: HTTP ${r.status}`;
      return { text: JSON.stringify(d) };
    }
    const xml = await r.text();
    const add = new Map();
    for (const t of xml.match(/<TimeSeries>[\s\S]*?<\/TimeSeries>/g) || []) {
      for (const per of t.match(/<Period>[\s\S]*?<\/Period>/g) || []) {
        const st = /<start>([^<]+)<\/start>/.exec(per);
        const rs = /<resolution>PT(\d+)M<\/resolution>/.exec(per);
        if (!st || !rs) continue;
        const t0 = Date.parse(st[1].length === 17 ? st[1].replace("Z", ":00Z") : st[1]) / 1000;
        const step = Number(rs[1]) * 60;
        let prev = null;
        const pts = {};
        for (const pt of per.match(/<Point>[\s\S]*?<\/Point>/g) || []) {
          const pos = /<position>(\d+)<\/position>/.exec(pt);
          const q = /<price\.amount>([-\d.]+)<\/price\.amount>/.exec(pt);
          if (pos && q) pts[Number(pos[1])] = Number(q[1]);
        }
        const en = /<end>([^<]+)<\/end>/.exec(per);
        const te = en ? Date.parse(en[1].length === 17 ? en[1].replace("Z", ":00Z") : en[1]) / 1000 : 0;
        const cnt = te > t0 ? Math.round((te - t0) / step) : Math.max(0, ...Object.keys(pts).map(Number));
        let carried = 0;
        for (let i = 1; i <= cnt; i++) {
          if (pts[i] !== undefined) { prev = pts[i]; carried = 0; } // ENTSO-E lässt gleiche Folgewerte aus
          else carried++;
          if (prev === null) continue;
          // Nur echte Werte: wird ein Wert länger als 6 Stunden nur durch Auffüllen fortgeschrieben, gilt das nicht als Börsenergebnis
          if (carried * step > 6 * 3600) continue;
          const tt = t0 + (i - 1) * step;
          if (tt > last) add.set(tt, prev);
        }
      }
    }
    if (!add.size) {
      d.diag = diag + `; ENTSO-E: keine neuen Werte (${xml.length} Zeichen, ${(xml.match(/<reason>[\s\S]*?<\/reason>/) || [""])[0].replace(/<[^>]+>/g, " ").trim().slice(0, 80)})`;
      return { text: JSON.stringify(d) };
    }
    const keys = [...add.keys()].sort((x, y) => x - y);
    d.unix_seconds = d.unix_seconds.concat(keys);
    d.price = d.price.concat(keys.map((k) => add.get(k)));
    d.diag = diag + `; ENTSO-E: +${keys.length} Werte bis ${dayOf(keys[keys.length - 1])}`;
    return { text: JSON.stringify(d) };
  } catch (e) {
    if (d) d.diag = diag + "; Fehler: " + String(e).slice(0, 60);
    return d ? { text: JSON.stringify(d) } : up;
  }
}

// Strommix (Energy-Charts, Fraunhofer ISE): nur erlaubte Abrufe, gemeinsamer Zwischenspeicher für alle Nutzer.
// Energy-Charts begrenzt die Anfragen je IP-Adresse; so ruft nur der Worker ab, höchstens alle paar Minuten je Reihe.
const EC_ENDPOINTS = new Set(["public_power", "cbpf", "cbet", "public_power_forecast", "ren_share_forecast", "installed_power"]);
const EC_TYPES = new Set(["solar", "wind_onshore", "wind_offshore", "load"]);
const EC_LIVE_TTL = 300; // Bereiche mit heutigem Tag: Daten kommen alle 15 Minuten
const EC_LONG_TTL = 3600; // lange Bereiche (Jahr) und reine Vergangenheit
const DATE_RE = /^\d{4}-\d{2}-\d{2}$/;

// Energy-Charts begrenzt die Abrufe (je IP, geteilt mit anderen Cloudflare-Nutzern): Bei 429 mehrmals mit wachsender Pause wiederholen (Gesamtdauer < 30 s, die App wartet 45 s).
const ecFailed = new Map();
async function ecUpstream(url) {
  if (Date.now() - (ecFailed.get(url) || 0) < 60000) return { error: json({ error: "upstream_unreachable" }, 502) };
  const pauses = [2000, 4000, 8000, 12000];
  for (let attempt = 0; attempt <= pauses.length; attempt++) {
    let r;
    try {
      r = await fetch(url, { headers: { "user-agent": "solarprognose-worker" }, signal: AbortSignal.timeout(6000) });
    } catch (e) {
      ecFailed.set(url, Date.now());
      return { error: json({ error: "upstream_unreachable" }, 502) };
    }
    if (r.status === 429 && attempt < pauses.length) {
      const ra = Number(r.headers.get("retry-after"));
      const wait = Number.isFinite(ra) && ra > 0 ? Math.min(ra * 1000, pauses[attempt]) : pauses[attempt];
      await new Promise((res) => setTimeout(res, wait));
      continue;
    }
    if (r.status >= 500) ecFailed.set(url, Date.now());
    if (!r.ok) return { error: json({ error: "upstream_error", status: r.status }, 502) };
    return { text: await r.text() };
  }
  return { error: json({ error: "upstream_error", status: 429 }, 502) };
}

// Plan für einen Energy-Charts-Abruf: Schlüssel, Zwischenspeicherzeit, Adresse beim Anbieter.
function ecPlan(endpoint, url) {
  if (!EC_ENDPOINTS.has(endpoint)) return { error: json({ error: "not_found" }, 404) };
  const q = new URLSearchParams();
  q.set("country", "de");
  let ttl = 900;
  let live = false;
  let key = `https://cache.invalid/ec/${endpoint}`;
  if (endpoint === "installed_power") {
    q.set("time_step", "monthly");
    q.set("installation_decommission", "false");
    return { key, ttl: 86400, live: false, upstream: `https://api.energy-charts.info/installed_power?${q.toString()}` };
  }
  if (endpoint !== "ren_share_forecast") {
    const start = url.searchParams.get("start") || "";
    const end = url.searchParams.get("end") || "";
    if (!DATE_RE.test(start) || !DATE_RE.test(end)) return { error: json({ error: "bad_dates" }, 400) };
    const ds = Date.parse(start + "T00:00:00Z");
    const de = Date.parse(end + "T00:00:00Z");
    const days = (de - ds) / 86400000;
    if (!Number.isFinite(days) || days < 0 || days > 400 || ds < Date.parse("2015-01-01T00:00:00Z")) {
      return { error: json({ error: "bad_dates" }, 400) };
    }
    q.set("start", start);
    q.set("end", end);
    key += `/${start}/${end}`;
    ttl = days > 31 || end < berlinDate(0) ? EC_LONG_TTL : EC_LIVE_TTL;
    live = ttl === EC_LIVE_TTL;
    if (endpoint === "public_power" && url.searchParams.get("fill") === "1" && days <= 7) {
      return { key: key + "/fill2", ttl, live, fill: true, start, end, upstream: `https://api.energy-charts.info/public_power?${q.toString()}` };
    }
  }
  if (endpoint === "public_power_forecast") {
    const t = url.searchParams.get("production_type") || "";
    if (!EC_TYPES.has(t)) return { error: json({ error: "bad_type" }, 400) };
    q.set("production_type", t);
    const ft = url.searchParams.get("ftype");
    const fType = ft === "day-ahead" || ft === "intraday" ? ft : "current";
    q.set("forecast_type", fType);
    key += `/${t}/${fType}`;
    ttl = 2400; // Prognosereihen: der Hintergrundlauf erneuert sie alle ~30 Minuten; Anfragen dürfen sie bis 40 Minuten aus dem Speicher liefern, statt beim begrenzten Energy-Charts abzufragen
    live = false;
  }
  return { key, ttl, live, upstream: `https://api.energy-charts.info/${endpoint}?${q.toString()}` };
}

// Dauerhafter Speicher (KV): überall gleich sichtbar, anders als der Zwischenspeicher je Rechenzentrum. Optional.
// Alle Reihen liegen gebündelt in je EINEM Eintrag (ec = Energy-Charts, xb = Grenzflüsse): ein Hintergrundlauf kostet so nur einen Schreibvorgang
// (kostenloser Tarif: 1000 pro Tag). Geschrieben wird nur von den Hintergrundläufen (kvFlush), Anfragen lesen höchstens.
const BUNDLES = {};
const bundleName = (key) => (key.startsWith("xb:") ? "xb" : "ec");
async function bundleLoad(env, name, force) {
  const m = BUNDLES[name];
  if (!force && m && Date.now() - m.loaded < 20000) return m.data;
  let data = m ? m.data : {};
  if (env && env.CACHE) {
    try {
      const txt = await env.CACHE.get("bundle:" + name, "text");
      data = txt ? JSON.parse(txt) : {};
    } catch (e) {
      // KV nicht erreichbar (z. B. Tageslimit): mit dem Stand im Arbeitsspeicher weitermachen
    }
  }
  BUNDLES[name] = { data, loaded: Date.now(), dirty: m ? m.dirty : false };
  return data;
}
async function kvRead(env, key) {
  if (!env || !env.CACHE) return null;
  const e = (await bundleLoad(env, bundleName(key), false))[key];
  return e ? { text: e.v, t: e.t || 0 } : null;
}
async function kvWrite(env, key, text) {
  if (!env || !env.CACHE) return;
  const name = bundleName(key);
  const data = await bundleLoad(env, name, false);
  data[key] = { t: Date.now(), v: text };
  BUNDLES[name].dirty = true;
}
// Schreibt das Bündel einmal (nur wenn sich etwas geändert hat); Einträge älter als 24 h fallen heraus
async function kvFlush(env, name) {
  const m = BUNDLES[name];
  if (!env || !env.CACHE || !m || !m.dirty) return;
  const lim = Date.now() - 86400000;
  for (const k of Object.keys(m.data)) if ((m.data[k].t || 0) < lim) delete m.data[k];
  try {
    await env.CACHE.put("bundle:" + name, JSON.stringify(m.data), { expirationTtl: 86400 });
    m.dirty = false;
  } catch (e) {}
}

// Ein Tag, ausgeschnitten aus der bereitliegenden Wochenreihe (spart den langsamen Abruf bei ENTSO-E)
async function daySlice(env, plan) {
  if (plan.start !== plan.end || plan.end !== berlinDate(0)) return null;
  const week = await kvRead(env, `https://cache.invalid/ec/public_power/${berlinDate(-6)}/${plan.end}/fill2`);
  if (!week || Date.now() - week.t > 3600 * 1000) return null;
  const o = JSON.parse(week.text);
  const from = berlinMidnight(plan.start);
  const i = o.unix_seconds.findIndex((t) => t >= from);
  if (i < 0) return null;
  o.unix_seconds = o.unix_seconds.slice(i);
  for (const x of o.production_types) x.data = x.data.slice(i);
  if (o.forecast_from) o.forecast_from = Math.max(o.forecast_from, from);
  return JSON.stringify(o);
}

async function ec(endpoint, url, env, ctx) {
  const plan = ecPlan(endpoint, url);
  if (plan.error) return plan.error;
  if (plan.fill) {
    const day = await daySlice(env, plan);
    if (day) return new Response(day, { status: 200, headers: { ...JSON_HEADERS, "cache-control": "public, max-age=300" } });
  }
  // Frische je Art: Live-Reihen werden im Hintergrund alle 5 Minuten erneuert, Prognosen alle 30
  const kv = await kvRead(env, plan.key);
  const window = plan.fill ? 3600 : plan.live ? 900 : plan.ttl; // Ersatzreihe lieber sofort als 20 s warten
  if (kv && Date.now() - kv.t < window * 1000) {
    return new Response(kv.text, { status: 200, headers: { ...JSON_HEADERS, "cache-control": `public, max-age=${Math.min(plan.ttl, 300)}` } });
  }
  const res = await cached(ctx, plan.key, plan.ttl, async () => {
    const up = await ecUpstream(plan.upstream);
    if (plan.fill) {
      const text = await filled(env, plan, up.text);
      if (text) return { text };
      if (kv && Date.now() - kv.t < 3 * 3600 * 1000) return { text: kv.text };
      return up;
    }
    // Strommix und Netzlast bei Ausfall aus ENTSO-E (frischer als ein alter Speicherstand)
    if (up.error && endpoint === "public_power") {
      const st = await siteMix(url.searchParams.get("start"), url.searchParams.get("end"));
      if (st) return { text: st };
      if (kv && Date.now() - kv.t < 3 * 3600 * 1000) return { text: kv.text };
      const alt = await entsoePower(env, url.searchParams.get("start"), url.searchParams.get("end"));
      if (alt) return { text: alt };
    }
    // Fällt der Anbieter aus, lieber veraltete Daten als nichts
    // ... aber nur begrenzt: Live-Reihen (heutiger Tag) höchstens 3 Stunden alt, sonst Fehler melden, damit die App direkt abruft
    if (up.error && kv && (!plan.live || Date.now() - kv.t < 3 * 3600 * 1000)) return { text: kv.text };
    return up;
  });
  if (!res.ok && (endpoint === "cbpf" || endpoint === "cbet")) {
    return new Response('{"unix_seconds":[],"countries":[]}', { status: 200, headers: { ...JSON_HEADERS, "cache-control": "public, max-age=60" } });
  }
  return res;
}

// ---------- Ersatzquellen, falls Energy-Charts ausfällt ----------

// Energy-Charts, falls aktuell; sonst ENTSO-E mit Prognose für fehlenden Wind/Solar. null, wenn beides nichts liefert.
async function filled(env, plan, ecText) {
  const to = berlinMidnight(new Date(Date.parse(plan.end + "T00:00:00Z") + 86400000).toISOString().slice(0, 10));
  const last = ecText ? powerLast(ecText) : 0;
  if (Math.min(Date.now() / 1000, to) - last < 2 * 3600) return ecText;
  const site = await siteMix(plan.start, plan.end);
  if (site && powerLast(site) > last) return site;
  const alt = await entsoePower(env, plan.start, plan.end, true);
  if (alt && powerLast(alt) > last) return alt;
  return ecText || null;
}

// aWATTar (Börsenpreise, Fair Use: 100 Abfragen am Tag): abgerufen wird NUR vom Hintergrundlauf um 13:00, 13:05,
// 13:10, 13:15, 14:00 und 14:30 deutscher Zeit (6 am Tag), nie durch Anfragen der App. Gespeichert wird nur, wenn sich die Antwort geändert hat.
async function warmAwattar(env) {
  if (!env.CACHE) return;
  const from = berlinMidnight(berlinDate(-2)) * 1000;
  const to = berlinMidnight(berlinDate(2)) * 1000;
  try {
    const r = await fetch(`https://api.awattar.de/v1/marketdata?start=${from}&end=${to}`, {
      headers: { "user-agent": "solarprognose-worker" },
      signal: AbortSignal.timeout(10000),
    });
    if (!r.ok) return; // nicht wiederholen, der letzte Stand bleibt
    const rows = (JSON.parse(await r.text()).data || [])
      .filter((x) => Number.isFinite(x.marketprice))
      .map((x) => [x.start_timestamp / 1000, x.end_timestamp / 1000, x.marketprice]);
    if (!rows.length) return;
    const txt = JSON.stringify(rows);
    if ((await env.CACHE.get("aw:DE", "text")) !== txt) await env.CACHE.put("aw:DE", txt, { expirationTtl: 172800 });
  } catch (e) {}
}

// Hängt an die Preisreihe an, was noch fehlt (Stundenpreise als vier Viertelstunden)
async function addAwattar(d, env) {
  if (!env || !env.CACHE) return;
  try {
    const txt = await env.CACHE.get("aw:DE", "text");
    if (!txt) return;
    const last = d.unix_seconds.length ? d.unix_seconds[d.unix_seconds.length - 1] : 0;
    // Eine Stunde, die schon teilweise vorhanden ist, nur um die fehlenden Viertel ergänzen
    let added = 0;
    for (const [a, b, price] of JSON.parse(txt)) {
      for (let t = a; t < b; t += 900) {
        if (t > last) { d.unix_seconds.push(t); d.price.push(price); added++; }
      }
    }
    if (added) d.diag = (d.diag || "") + `; aWATTar: +${added} Werte`;
  } catch (e) {}
}

// Sekunden um 0 Uhr deutscher Zeit
function berlinMidnight(date) {
  const t = Date.parse(date + "T00:00:00Z");
  const h = Number(new Intl.DateTimeFormat("en-GB", { timeZone: "Europe/Berlin", hour: "2-digit", hourCycle: "h23" }).format(new Date(t - 7200000)));
  return (t - (h === 0 ? 7200000 : 3600000)) / 1000;
}

// Erzeugungsarten nach ENTSO-E, benannt wie bei Energy-Charts (danach sortiert die App)
const PSR = {
  B01: "Biomass", B02: "Fossil brown coal / lignite", B03: "Fossil coal-derived gas", B04: "Fossil gas", B05: "Fossil hard coal",
  B06: "Fossil oil", B07: "Fossil oil shale", B08: "Fossil peat", B09: "Geothermal", B10: "Hydro pumped storage",
  B11: "Hydro Run-of-River", B12: "Hydro water reservoir", B13: "Marine", B14: "Nuclear", B15: "Other renewables",
  B16: "Solar", B17: "Waste", B18: "Wind offshore", B19: "Wind onshore", B20: "Others", B25: "Battery storage",
};

// Liest die Zeitreihen eines ENTSO-E-Dokuments in series[Name] = Map(Sekunden -> MW)
function loadParse(xml, series, nameOf) {
  for (const ts of xml.match(/<TimeSeries>[\s\S]*?<\/TimeSeries>/g) || []) {
    const name = nameOf(ts);
    if (!name) continue;
    const m = series.get(name) || new Map();
    series.set(name, m);
    for (const per of ts.match(/<Period>[\s\S]*?<\/Period>/g) || []) {
      const st = /<start>([^<]+)<\/start>/.exec(per);
      const en = /<end>([^<]+)<\/end>/.exec(per);
      const rs = /<resolution>PT(\d+)M<\/resolution>/.exec(per);
      if (!st || !en || !rs) continue;
      const t0 = Date.parse(st[1]) / 1000;
      const step = Number(rs[1]) * 60;
      const cnt = Math.round((Date.parse(en[1]) / 1000 - t0) / step);
      const pts = new Map();
      const re = /<position>(\d+)<\/position>\s*<quantity>([-\d.]+)<\/quantity>/g;
      for (let x; (x = re.exec(per)); ) pts.set(Number(x[1]), Number(x[2]));
      let prev = null;
      for (let i = 1; i <= cnt; i++) {
        if (pts.has(i)) prev = pts.get(i); // gleiche Folgewerte lässt ENTSO-E aus
        if (prev === null) continue;
        for (let t = t0 + (i - 1) * step; t < t0 + i * step; t += 900) m.set(t, prev);
      }
    }
  }
}

// Strommix und Netzlast aus ENTSO-E im Format von Energy-Charts (höchstens 8 Tage)
async function entsoePower(env, start, end, fill) {
  if (!env.ENTSOE_TOKEN) return null;
  const from = berlinMidnight(start);
  const to = berlinMidnight(new Date(Date.parse(end + "T00:00:00Z") + 86400000).toISOString().slice(0, 10));
  if (!(to > from) || to - from > 8 * 86400 + 3600) return null;
  const base = `https://web-api.tp.entsoe.eu/api?securityToken=${encodeURIComponent(env.ENTSOE_TOKEN)}&processType=A16` +
    `&periodStart=${xbStamp(from * 1000)}&periodEnd=${xbStamp(to * 1000)}`;
  const get = async (q) => {
    const r = await fetch(base + q, { headers: { "user-agent": "solarprognose-worker" }, signal: AbortSignal.timeout(40000) });
    return r.ok ? r.text() : null;
  };
  try {
    // fill: fehlende Wind- und Solarwerte aus der Day-Ahead-Prognose (A69) ergänzen und so kennzeichnen
    const progOnce = () => fetch(base.replace("processType=A16", "processType=A01") + `&documentType=A69&in_Domain=${XB_DE}`, { headers: { "user-agent": "solarprognose-worker" }, signal: AbortSignal.timeout(40000) })
      .then((r) => (r.ok ? r.text() : null)).catch(() => null);
    const prog = fill ? progOnce().then((t) => t || progOnce()) : Promise.resolve(null);
    const [gen, load] = await Promise.all([
      get(`&documentType=A75&in_Domain=${XB_DE}`),
      get(`&documentType=A65&outBiddingZone_Domain=${XB_DE}`),
    ]);
    if (!gen || !load) return null;
    const series = new Map();
    loadParse(gen, series, (ts) => {
      const n = PSR[(/<psrType>(B\d+)<\/psrType>/.exec(ts) || [])[1]];
      if (!n) return null;
      return ts.includes("<outBiddingZone_Domain.mRID") ? n + " consumption" : n;
    });
    loadParse(load, series, () => "Load");
    let forecastFrom = 0;
    const fc = await prog;
    if (fill && !fc) return null;
    if (fc) {
      const est = new Map();
      loadParse(fc, est, (ts) => PSR[(/<psrType>(B\d+)<\/psrType>/.exec(ts) || [])[1]] || null);
      const wind = series.get("Wind onshore");
      const lastReal = wind && wind.size ? Math.max(...wind.keys()) : from - 900;
      for (const [name, m] of est) {
        const real = series.get(name) || new Map();
        series.set(name, real);
        for (const [t, v] of m) if (!real.has(t)) real.set(t, v);
      }
      if (est.has("Wind onshore")) forecastFrom = Math.max(from, lastReal + 900);
    }
    const all = new Set();
    for (const m of series.values()) for (const t of m.keys()) if (t >= from && t < to) all.add(t);
    const grid = [...all].sort((a, b) => a - b);
    if (!series.has("Load") || !series.has("Wind onshore")) return null;
    // Last kommt früher als die Erzeugung: am Ende abschneiden, sonst zeigt die App Wind und Solar mit 0
    const need = ["Load", "Wind onshore", "Wind offshore", "Solar"].filter((n) => series.has(n));
    while (grid.length && !need.every((n) => series.get(n).has(grid[grid.length - 1]))) grid.pop();
    if (!grid.length) return null;
    return JSON.stringify({
      unix_seconds: grid,
      production_types: [...series].map(([name, m]) => ({ name, data: grid.map((t) => (m.has(t) ? m.get(t) : null)) })),
      source: "ENTSO-E Transparency Platform",
      ...(forecastFrom && forecastFrom <= grid[grid.length - 1] ? { forecast_from: forecastFrom } : {}),
    });
  } catch (e) {
    return null;
  }
}


// ---------- Energy-Charts-Webseite als Quelle (statische Wochendateien) ----------
// Die Webseite energy-charts.info lädt ihre Reihen aus Dateien wie /charts/power/data/de/week_2026_53.json (Istwerte + eigene "Prognose"-Reihen),
// unabhängig von api.energy-charts.info. Ist die API gestört (z. B. 504), kommen die Daten von dort. Kein dokumentierter Weg: darum nur als Ersatz.
function isoWeekOf(dateStr) {
  const d = new Date(Date.parse(dateStr + "T00:00:00Z"));
  const day = (d.getUTCDay() + 6) % 7; // Montag = 0
  d.setUTCDate(d.getUTCDate() - day + 3); // Donnerstag der Woche
  const year = d.getUTCFullYear();
  const jan1 = Date.UTC(year, 0, 1);
  return [year, 1 + Math.floor((d.getTime() - jan1) / 86400000 / 7)];
}
const SITE_MEMO = new Map();
async function siteWeekFile(year, week) {
  const key = year + "_" + week;
  const hit = SITE_MEMO.get(key);
  if (hit && Date.now() - hit.t < 120000) return hit.v;
  let v = null;
  for (const w of [String(week).padStart(2, "0"), String(week)]) {
    try {
      const r = await fetch(`https://www.energy-charts.info/charts/power/data/de/week_${year}_${w}.json`, { headers: { "user-agent": "solarprognose-worker" }, signal: AbortSignal.timeout(15000) });
      if (!r.ok) continue;
      const j = JSON.parse(await r.text());
      if (Array.isArray(j) && j.length && j[0].xAxisValues) { v = j; break; }
    } catch (e) {}
  }
  SITE_MEMO.set(key, { t: Date.now(), v });
  return v;
}
// Liest Wochendateien für [startDate, endDate] und liefert { act: Map(id -> Map(sek -> Wert)), fc: Map(id -> Map), names: Map(id -> Name) }
async function siteData(startDate, endDate) {
  const weeks = new Map();
  for (let d = Date.parse(startDate + "T00:00:00Z"); d <= Date.parse(endDate + "T00:00:00Z") + 86400000; d += 86400000) {
    const [y, w] = isoWeekOf(new Date(d).toISOString().slice(0, 10));
    weeks.set(y + "_" + w, [y, w]);
  }
  const act = new Map(), fc = new Map(), names = new Map();
  let any = false;
  for (const [y, w] of weeks.values()) {
    const j = await siteWeekFile(y, w);
    if (!j) continue;
    any = true;
    const xs = j[0].xAxisValues;
    for (const s of j) {
      const nm = (s.name && (s.name.en || s.name.de)) || "";
      const isFc = !!s.linkedTo || /prognos|forecast|geplant|planned/i.test(nm);
      const id = s.linkedTo || s.id || nm;
      if (isFc && !s.linkedTo) continue;
      const target = isFc ? fc : act;
      if (!isFc) names.set(id, s.id === "load" ? "Load" : nm);
      const m = target.get(id) || new Map();
      target.set(id, m);
      const d = s.data || [];
      for (let i = 0; i < Math.min(d.length, xs.length); i++) {
        let v = d[i];
        if (Array.isArray(v)) v = v[1];
        if (v !== null && v !== undefined) m.set(Math.round(xs[i] / 1000), v);
      }
    }
  }
  return any ? { act, fc, names } : null;
}
// Strommix im Format von public_power. Wie die Stromampel von Energy-Charts: gemeldete Istwerte, danach je Reihe die Prognose ("forecast"/"planned" der Seite),
// die bei jeder Reihe dort anschließt, wo die Istwerte enden. Der Verlauf wird bei "jetzt" abgeschnitten (nie Prognose für später am Tag).
async function siteMix(start, end) {
  try {
    const sd = await siteData(start, end);
    if (!sd) return null;
    const from = berlinMidnight(start);
    const to = berlinMidnight(new Date(Date.parse(end + "T00:00:00Z") + 86400000).toISOString().slice(0, 10));
    const nowSlot = Math.floor(Date.now() / 1000 / 900) * 900;
    const series = new Map();
    const lastReal = new Map();
    for (const [id, m] of sd.act) {
      series.set(id, new Map(m));
      let mx = 0;
      for (const k of m.keys()) if (k > mx) mx = k;
      lastReal.set(id, mx);
    }
    for (const [id, f] of sd.fc) {
      const real = series.get(id);
      if (!real) continue;
      for (const [t, v] of f) if (!real.has(t)) real.set(t, v);
    }
    if (!series.has("load") || !series.has("wind_onshore")) return null;
    const all = new Set();
    for (const m of series.values()) for (const t of m.keys()) if (t >= from && t < to && t <= nowSlot) all.add(t);
    const grid = [...all].sort((a, b) => a - b);
    const CORE = ["load", "wind_onshore", "wind_offshore", "solar", "fossil_brown_coal_lignite", "fossil_hard_coal", "fossil_gas", "biomass", "hydro_run-of-river"];
    const pflicht = CORE.filter((id) => series.has(id) && series.get(id).size > 0);
    while (grid.length && !pflicht.every((id) => series.get(id).has(grid[grid.length - 1]))) grid.pop();
    if (!grid.length) return null;
    // Prognose beginnt je Reihe nach dem letzten Istwert: frühester Beginn unter den wichtigen Reihen
    let fcFrom = 0;
    for (const id of pflicht) {
      if (!sd.fc.has(id)) continue;
      const t0 = (lastReal.get(id) || 0) + 900;
      if (!fcFrom || t0 < fcFrom) fcFrom = t0;
    }
    return JSON.stringify({
      unix_seconds: grid,
      production_types: [...series].map(([id, m]) => ({ name: sd.names.get(id) || id, data: grid.map((t) => (m.has(t) ? m.get(t) : null)) })),
      source: "Energy-Charts (Webseite)",
      ...(fcFrom && fcFrom <= grid[grid.length - 1] ? { forecast_from: Math.max(fcFrom, from) } : {}),
    });
  } catch (e) {
    return null;
  }
}

// Jüngster Zeitpunkt, für den Netzlast und Wind gemeldet sind (das braucht die App); 0, wenn keiner
function powerLast(text) {
  try {
    const o = JSON.parse(text);
    const need = o.production_types.filter((p) => /^(load|wind onshore|wind offshore)$/i.test(p.name));
    for (let i = o.unix_seconds.length - 1; i >= 0; i--) {
      if (need.length && need.every((p) => p.data[i] !== null && p.data[i] !== undefined)) return o.unix_seconds[i];
    }
  } catch (e) {}
  return 0;
}

// Energy-Charts antwortet bei Störungen auch mit 200 und altem Stand: dann die neuere Reihe aus ENTSO-E nehmen
async function freshPower(res, url, env, ctx) {
  if (!res.ok || !env.ENTSOE_TOKEN) return res;
  const start = url.searchParams.get("start");
  const end = url.searchParams.get("end");
  const text = await res.clone().text();
  if (text.includes("ENTSO-E Transparency Platform")) return res; // schon der Ersatz
  const to = berlinMidnight(new Date(Date.parse(end + "T00:00:00Z") + 86400000).toISOString().slice(0, 10));
  const last = powerLast(text);
  if (Math.min(Date.now() / 1000, to) - last < 2 * 3600) return res;
  const alt = await cached(ctx, `https://cache.invalid/entsoe/${start}/${end}`, 600, async () => {
    const t = await entsoePower(env, start, end);
    return t ? { text: t } : { error: json({ error: "entsoe_unavailable" }, 502) };
  });
  if (!alt.ok) return res;
  return powerLast(await alt.clone().text()) > last ? alt : res;
}

// Prognosepaket: Solar, Wind (Land, See) und Last in einem Abruf, auf ein gemeinsames Zeitraster gelegt (je Typ letzter Wert bis 1 h davor).
async function fcnow(url, env, ctx) {
  const start = url.searchParams.get("start") || "";
  const end = url.searchParams.get("end") || start;
  if (!DATE_RE.test(start) || !DATE_RE.test(end)) return json({ error: "bad_dates" }, 400);
  // Energy-Charts liefert bis einschließlich 23:45 des Enddatums (Ende ist nicht inklusive bis zum Folgetag): einen Tag länger abfragen
  const endPlus = new Date(Date.parse(end + "T00:00:00Z") + 86400000).toISOString().slice(0, 10);
  const types = ["solar", "wind_onshore", "wind_offshore", "load"];
  const series = {};
  const missing = [];
  let sd = null;
  try { sd = await siteData(start, end); } catch (e) {}
  for (const t of types) {
    try {
      // Seite: Istwerte, danach Prognose (die Prognosereihe der Seite beginnt erst später, die Istwerte schließen die Lücke)
      const sf0 = sd && sd.fc.get(t);
      let sf = null;
      if (sf0 && sf0.size) {
        sf = new Map((sd.act.get(t)) || []);
        for (const [k, v] of sf0) if (!sf.has(k)) sf.set(k, v);
      }
      if (sf && sf.size) {
        let mx = 0;
        for (const k of sf.keys()) if (k > mx) mx = k;
        if (mx >= Date.now() / 1000 + 3 * 3600) { series[t] = sf; continue; }
      }
      // Wie auf der Energy-Charts-Seite: die Day-Ahead-Prognose deckt den ganzen Tag ab; "current" ist für die Zeit ab jetzt oft leer und nur Ersatz.
      // (Wenige Abrufe, weil Energy-Charts nur etwa 2 Anfragen pro Minute erlaubt.)
      const m = new Map();
      const nowSec = Date.now() / 1000;
      for (const ft of ["day-ahead", "current", "intraday"]) {
        const u = new URL("https://x/ec/public_power_forecast");
        u.searchParams.set("start", start);
        u.searchParams.set("end", endPlus);
        u.searchParams.set("production_type", t);
        u.searchParams.set("ftype", ft);
        const r = await ec("public_power_forecast", u, env, ctx);
        if (!r.ok) continue;
        const o = await r.json();
        const ts = o.unix_seconds || [];
        const vs = o.forecast_values || o.data || [];
        for (let i = 0; i < Math.min(ts.length, vs.length); i++) if (vs[i] !== null && vs[i] !== undefined && !m.has(ts[i])) m.set(ts[i], vs[i]);
        let maxKey = 0;
        for (const k of m.keys()) if (k > maxKey) maxKey = k;
        if (maxKey >= nowSec + 3 * 3600) break;
      }
      if (m.size === 0) missing.push(t); else series[t] = m;
    } catch (e) {
      missing.push(t);
    }
  }
  const all = new Set();
  for (const t of Object.keys(series)) for (const k of series[t].keys()) all.add(k);
  const grid = [...all].sort((a, b) => a - b);
  const out = { t: grid, missing };
  for (const t of types) {
    if (!series[t]) continue;
    const keys = [...series[t].keys()].sort((a, b) => a - b);
    let j = -1;
    out[t] = grid.map((g) => {
      while (j + 1 < keys.length && keys[j + 1] <= g) j++;
      return j >= 0 && g - keys[j] <= 3600 ? series[t].get(keys[j]) : null;
    });
  }
  return new Response(JSON.stringify(out), { status: 200, headers: { ...JSON_HEADERS, "cache-control": "public, max-age=300" } });
}

// Hintergrundlauf (alle 5 Minuten): hält die Reihen der Tagesansicht frisch, mit Pausen wegen des Anfragelimits.
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
async function warm(env) {
  if (!env.CACHE) return;
  await bundleLoad(env, "ec", true);
  const gap = env.WARM_GAP_MS !== undefined ? Number(env.WARM_GAP_MS) : 20000;
  // KV erlaubt im kostenlosen Tarif nur 1000 Schreibvorgänge am Tag (Stand 29.12.: schon um 10:35 Uhr 50 % verbraucht): darum ein gebündelter Eintrag je Lauf; Live-Reihen alle 10 Minuten, Prognosen alle 30
  const today = berlinDate(0);
  const yesterday = berlinDate(-1);
  const hour = Number(new Intl.DateTimeFormat("en-GB", { timeZone: "Europe/Berlin", hour: "2-digit", hour12: false }).format(new Date()));
  const days = hour < 6 ? [[yesterday, yesterday], [today, today], [yesterday, today]] : [[today, today]];
  const jobs = [];
  const mk = (ep, params) => {
    const u = new URL("https://x/ec/" + ep);
    for (const [k, v] of Object.entries(params)) u.searchParams.set(k, v);
    return { ep, u };
  };
  for (const [s, e] of days) {
    jobs.push({ ...mk("public_power", { start: s, end: e }), minAge: 540 });
    jobs.push({ ...mk("cbpf", { start: s, end: e }), minAge: 540 });
  }
  for (const t of ["solar", "wind_onshore", "wind_offshore", "load"]) {
    // Dieselben Abfragen wie /fcnow (Day-Ahead, Ende einen Tag später), damit die App sie aus dem Speicher bekommt
    const fcDays = hour < 6 ? [[today, today], [yesterday, today]] : [[today, today]];
    for (const [s, e] of fcDays) {
      const e1 = new Date(Date.parse(e + "T00:00:00Z") + 86400000).toISOString().slice(0, 10);
      jobs.push({ ...mk("public_power_forecast", { start: s, end: e1, production_type: t, ftype: "day-ahead" }), minAge: 1700 });
    }
  }
  jobs.push({ ...mk("ren_share_forecast", {}), minAge: 1700 });
  // Woche für die Netzlast- und Wochenansicht
  const weekAgo = berlinDate(-6);
  jobs.push({ ...mk("public_power", { start: weekAgo, end: today }), minAge: 540 });
  jobs.push({ ...mk("public_power", { start: weekAgo, end: today, fill: "1" }), minAge: 540 });
  let first = true;
  for (const j of jobs) {
    const plan = ecPlan(j.ep, j.u);
    if (plan.error) continue;
    const kv = await kvRead(env, plan.key);
    if (kv && Date.now() - kv.t < j.minAge * 1000) continue;
    if (!first) await sleep(gap);
    first = false;
    const up = await ecUpstream(plan.upstream);
    let text = up.text;
    if (plan.fill) {
      text = await filled(env, plan, up.text);
      // nie einen neueren Stand durch einen älteren ersetzen
      if (kv && (!text || powerLast(kv.text) > powerLast(text))) text = kv.text;
    }
    else if (j.ep === "public_power") {
      const s = j.u.searchParams.get("start");
      const e = j.u.searchParams.get("end");
      const to = berlinMidnight(new Date(Date.parse(e + "T00:00:00Z") + 86400000).toISOString().slice(0, 10));
      const last = text ? powerLast(text) : 0;
      if (Math.min(Date.now() / 1000, to) - last >= 2 * 3600) {
        const alt = await entsoePower(env, s, e);
        if (alt && powerLast(alt) > last) text = alt;
      }
    }
    if (text) await kvWrite(env, plan.key, text);
  }
  await kvFlush(env, "ec");
}

async function search(url, env, ctx) {
  const name = (url.searchParams.get("name") || "").trim();
  if (name.length < 2 || name.length > 60) return json({ error: "bad_name" }, 400);

  return cached(ctx, `https://cache.invalid/search/${encodeURIComponent(name.toLowerCase())}`, SEARCH_TTL, () => {
    return upstream(openMeteo(env, "geocoding-api", `name=${encodeURIComponent(name)}&count=8&language=de&format=json`));
  });
}

// Grenzüberschreitende Austauschfahrpläne (ENTSO-E Transparency, Day-ahead-Handelsfahrpläne, stündlich): Import/Export für "jetzt",
// weil die gemessenen Flüsse erst Stunden später vorliegen. Antwort: { t: [Sekunden], imp: [MW], exp: [MW] } je Stunde, Summe aller Grenzen.
const XB_DE = "10Y1001A1001A82H";
const XB_NEIGHBORS = [
  "10YAT-APG------L", "10YBE----------2", "10YCH-SWISSGRIDZ", "10YCZ-CEPS-----N", "10YDK-1--------W", "10YDK-2--------M",
  "10YFR-RTE------C", "10YNL----------L", "10YNO-2--------T", "10YPL-AREA-----S", "10Y1001A1001A47J",
];
const XB_TTL = 1800;

function xbStamp(ms) {
  const d = new Date(ms);
  const p = (n) => String(n).padStart(2, "0");
  return `${d.getUTCFullYear()}${p(d.getUTCMonth() + 1)}${p(d.getUTCDate())}${p(d.getUTCHours())}${p(d.getUTCMinutes())}`;
}

// Liest alle Zeitreihen eines ENTSO-E-Dokuments und liefert { sekunden: MW } (Viertelstunden/Stunden auf Stunden gemittelt)
function xbParse(xml) {
  const out = new Map();
  const cnt = new Map();
  for (const ts of xml.match(/<TimeSeries>[\s\S]*?<\/TimeSeries>/g) || []) {
    for (const per of ts.match(/<Period>[\s\S]*?<\/Period>/g) || []) {
      const st = /<start>([^<]+)<\/start>/.exec(per);
      const rs = /<resolution>PT(\d+)M<\/resolution>/.exec(per);
      if (!st || !rs) continue;
      const t0 = Date.parse(st[1].length === 17 ? st[1].replace("Z", ":00Z") : st[1]) / 1000;
      const step = Number(rs[1]) * 60;
      for (const pt of per.match(/<Point>[\s\S]*?<\/Point>/g) || []) {
        const pos = /<position>(\d+)<\/position>/.exec(pt);
        const q = /<quantity>([-\d.]+)<\/quantity>/.exec(pt);
        if (!pos || !q) continue;
        const t = t0 + (Number(pos[1]) - 1) * step;
        const h = Math.floor(t / 3600) * 3600;
        out.set(h, (out.get(h) || 0) + Number(q[1]));
        cnt.set(h, (cnt.get(h) || 0) + 1);
      }
    }
  }
  // Mittel je Stunde (bei Viertelstunden 4 Werte, bei Stundenwerten 1)
  for (const [h, n] of cnt) out.set(h, out.get(h) / n);
  return out;
}

async function xbFlow(env, from, to, ps, pe, phys) {
  const kind = phys ? "documentType=A11" : "documentType=A09&contract_MarketAgreement.Type=A01";
  const u = `https://web-api.tp.entsoe.eu/api?securityToken=${encodeURIComponent(env.ENTSOE_TOKEN)}&${kind}` +
    `&in_Domain=${to}&out_Domain=${from}&periodStart=${ps}&periodEnd=${pe}`;
  try {
    const r = await fetch(u, { headers: { "user-agent": "solarprognose-worker" } });
    if (!r.ok) return { ok: r.status === 400, map: new Map() }; // 400 = keine Daten für diese Richtung
    return { ok: true, map: xbParse(await r.text()) };
  } catch (e) {
    return { ok: false, map: new Map() };
  }
}

// Rechnet Fahrpläne (phys=false) oder gemessene Flüsse (phys=true) für gestern bis morgen; liefert { t, imp, exp } oder null.
async function xbCompute(env, phys) {
  const ps = xbStamp(Date.parse(berlinDate(-1) + "T00:00:00Z") - 2 * 3600 * 1000);
  const pe = xbStamp(Date.parse(berlinDate(0) + "T00:00:00Z") + 26 * 3600 * 1000);
  const imp = new Map();
  const exp = new Map();
  const hc = new Map();
  let good = 0;
  const jobs = [];
  for (const n of XB_NEIGHBORS) {
    jobs.push(xbFlow(env, n, XB_DE, ps, pe, phys).then((r) => { if (r.ok) good++; for (const [h, v] of r.map) { imp.set(h, (imp.get(h) || 0) + v); hc.set(h, (hc.get(h) || 0) + 1); } }));
    jobs.push(xbFlow(env, XB_DE, n, ps, pe, phys).then((r) => { if (r.ok) good++; for (const [h, v] of r.map) { exp.set(h, (exp.get(h) || 0) + v); hc.set(h, (hc.get(h) || 0) + 1); } }));
  }
  await Promise.all(jobs);
  if (good < XB_NEIGHBORS.length * 2 * 0.7 || imp.size + exp.size === 0) return null;
  // Jüngste Stunden sind bei den gemessenen Flüssen oft lückenhaft (erst einzelne Grenzen gemeldet): solche Stunden weglassen
  const mx = Math.max(0, ...hc.values());
  const hs = [...new Set([...imp.keys(), ...exp.keys()])].filter((h) => !phys || (hc.get(h) || 0) >= mx * 0.8).sort((a, b) => a - b);
  if (!hs.length) return null;
  return { t: hs, imp: hs.map((h) => imp.get(h) || 0), exp: hs.map((h) => exp.get(h) || 0) };
}

// Vorab-Lauf (eigener Cron): hält Fahrpläne und gemessene Flüsse im Speicher, die App bekommt sie mit einem einzigen Abruf.
// Je Lauf höchstens eine der beiden Reihen (44 Abrufe in einem Lauf würden das Limit von 50 Unterabfragen sprengen).
async function warmXb(env) {
  if (!env.CACHE || !env.ENTSOE_TOKEN) return;
  await bundleLoad(env, "xb", true);
  const plan = await kvRead(env, "xb:plan");
  const phys = await kvRead(env, "xb:phys");
  const planOld = !plan || Date.now() - plan.t > 3000 * 1000;
  const physOld = !phys || Date.now() - phys.t > 540 * 1000;
  // Fehlt der Fahrplan oder ist er alt, kommt er zuerst (selten); sonst die gemessenen Flüsse
  if (planOld && (!plan || !physOld || Date.now() - phys.t < 1500 * 1000)) {
    const r = await xbCompute(env, false);
    if (r) await kvWrite(env, "xb:plan", JSON.stringify(r));
  } else if (physOld) {
    const r = await xbCompute(env, true);
    if (r) {
      await kvWrite(env, "xb:phys", JSON.stringify(r));
      await xbStatUpdate(env, plan, r);
    }
  }
  await kvFlush(env, "xb");
}

// Abweichungsstatistik: Netto (Import - Export) laut Fahrplan gegenüber dem später gemessenen Fluss, je Stunde, letzte 7 Tage.
async function xbStatUpdate(env, plan, phys) {
  if (!plan) return;
  let pj;
  try { pj = JSON.parse(plan.text); } catch (e) { return; }
  const pm = new Map();
  pj.t.forEach((h, i) => pm.set(h, pj.imp[i] - pj.exp[i]));
  const old = await kvRead(env, "xb:stat");
  let rec = {};
  try { if (old) rec = JSON.parse(old.text); } catch (e) {}
  let changed = false;
  const lim = Date.now() / 1000 - 7 * 86400;
  phys.t.forEach((h, i) => {
    if (!pm.has(h) || h < lim) return;
    const v = [Math.round(pm.get(h)), Math.round(phys.imp[i] - phys.exp[i])];
    if (!rec[h] || rec[h][1] !== v[1]) { rec[h] = v; changed = true; }
  });
  for (const k of Object.keys(rec)) if (Number(k) < lim) { delete rec[k]; changed = true; }
  if (changed) await kvWrite(env, "xb:stat", JSON.stringify(rec));
}

function xbStatSummary(text) {
  try {
    const rec = JSON.parse(text);
    const v = Object.values(rec);
    if (v.length < 3) return null;
    let abs = 0, bias = 0;
    for (const [a, b] of v) { abs += Math.abs(a - b); bias += a - b; }
    return { n: v.length, mae: Math.round(abs / v.length), bias: Math.round(bias / v.length) };
  } catch (e) { return null; }
}

async function xb(url, env, ctx) {
  if (!env.ENTSOE_TOKEN) return json({ error: "no_token" }, 503);
  // Aus dem Speicher; nur wenn dort nichts (oder viel zu Altes) liegt, einmalig direkt abrufen
  async function get(key, phys, maxAgeS) {
    const kv = await kvRead(env, key);
    if (kv && Date.now() - kv.t < maxAgeS * 1000) return JSON.parse(kv.text);
    const r = await xbCompute(env, phys);
    return r || (kv ? JSON.parse(kv.text) : null);
  }
  const [plan, phys] = await Promise.all([get("xb:plan", false, 7200), get("xb:phys", true, 2400)]);
  if (!plan && !phys) return json({ error: "entsoe_unavailable" }, 502);
  const st = await kvRead(env, "xb:stat");
  return json({ plan, phys, stat: st ? xbStatSummary(st.text) : null });
}

export default {
  async scheduled(event, env, ctx) {
    // Lauf abwarten (Cron-Läufe dürfen länger dauern als nachlaufende Aufgaben)
    const awHour = { "0,5,10,15 11,12 * * *": "13", "0,30 12,13 * * *": "14" }[event && event.cron];
    if (awHour) {
      const h = new Intl.DateTimeFormat("en-GB", { timeZone: "Europe/Berlin", hour: "2-digit", hourCycle: "h23" }).format(new Date(event.scheduledTime));
      if (h === awHour) await warmAwattar(env);
    } else if (event && event.cron === "4-59/10 * * * *") await warmXb(env);
    else await warm(env);
  },
  async fetch(request, env, ctx) {
    if (request.method !== "GET") return json({ error: "method_not_allowed" }, 405);
    if (env.APP_TOKEN && request.headers.get("x-app-token") !== env.APP_TOKEN) {
      return json({ error: "unauthorized" }, 401);
    }
    const url = new URL(request.url);
    if (url.pathname === "/fcnow") return fcnow(url, env, ctx);
    if (url.pathname === "/forecast") return forecast(url, env, ctx);
    if (url.pathname === "/profile") return profile(url, env, ctx);
    if (url.pathname === "/search") return search(url, env, ctx);
    if (url.pathname === "/yearly") return yearly(url, ctx);
    if (url.pathname === "/xb") return xb(url, env, ctx);
    if (url.pathname === "/prices") return prices(url, ctx, env);
    if (url.pathname === "/ec/public_power_forecast") {
      const r = await ec("public_power_forecast", url, env, ctx);
      if (r.status !== 502) return r;
      return new Response('{"unix_seconds":[],"forecast_values":[]}', { status: 200, headers: { ...JSON_HEADERS, "cache-control": "public, max-age=60" } });
    }
    if (url.pathname === "/ec/public_power" && url.searchParams.get("fill") === "1") return ec("public_power", url, env, ctx);
    if (url.pathname === "/ec/public_power") return freshPower(await ec("public_power", url, env, ctx), url, env, ctx);
    if (url.pathname.startsWith("/ec/")) return ec(url.pathname.slice(4), url, env, ctx);
    if (url.pathname === "/") return json({ ok: true, service: "solarprognose-api" });
    return json({ error: "not_found" }, 404);
  },
};
