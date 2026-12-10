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
    r = await fetch(url, { headers: { "user-agent": "solarprognose-worker" } });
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
  return cached(ctx, `https://cache.invalid/prices5/${bzn}/${start}`, PRICES_TTL, async () => {
    const r = await pricesBase(bzn, start, end, env);
    if (r.error) return r;
    try {
      const d = JSON.parse(r.text);
      if (Array.isArray(d.unix_seconds) && !d.unix_seconds.length) return { error: json({ error: "no_data", diag: d.diag }, 502) };
      d.surcharge = SURCHARGE;
      return { text: JSON.stringify(d) };
    } catch (e) {
      return r;
    }
  });
}

// Durchschnittliche Aufschläge auf den Börsenpreis für Haushalte (ct/kWh netto). Gilt nur für das genannte Jahr, zum Jahreswechsel aktualisieren.
// Quelle: BDEW-Strompreisanalyse 08/2026 (Haushalt, 3.500 kWh/Jahr). Ohne Beschaffung, Vertrieb und Marge des Anbieters.
const SURCHARGE = {
  year: 2026,
  netzentgelt: 9.24,
  konzession: 1.666,
  umlagen: 2.946, // Offshore 0,941 + KWKG 0,446 + Aufschlag besondere Netznutzung 1,559
  stromsteuer: 2.05,
  vat: 19,
  source: "BDEW-Strompreisanalyse 08/2026",
};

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
        for (let i = 1; i <= cnt; i++) {
          if (pts[i] !== undefined) prev = pts[i]; // ENTSO-E lässt gleiche Folgewerte aus
          if (prev === null) continue;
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
async function ecUpstream(url) {
  const pauses = [2000, 4000, 8000, 12000];
  for (let attempt = 0; attempt <= pauses.length; attempt++) {
    let r;
    try {
      r = await fetch(url, { headers: { "user-agent": "solarprognose-worker" } });
    } catch (e) {
      return { error: json({ error: "upstream_unreachable" }, 502) };
    }
    if (r.status === 429 && attempt < pauses.length) {
      const ra = Number(r.headers.get("retry-after"));
      const wait = Number.isFinite(ra) && ra > 0 ? Math.min(ra * 1000, pauses[attempt]) : pauses[attempt];
      await new Promise((res) => setTimeout(res, wait));
      continue;
    }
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
  }
  if (endpoint === "public_power_forecast") {
    const t = url.searchParams.get("production_type") || "";
    if (!EC_TYPES.has(t)) return { error: json({ error: "bad_type" }, 400) };
    q.set("production_type", t);
    const ft = url.searchParams.get("ftype");
    const fType = ft === "day-ahead" || ft === "intraday" ? ft : "current";
    q.set("forecast_type", fType);
    key += `/${t}/${fType}`;
    ttl = 1200; // Prognosereihen: alle 20 Minuten erneuern (KV-Schreibgrenze beachten)
    live = false;
  }
  return { key, ttl, live, upstream: `https://api.energy-charts.info/${endpoint}?${q.toString()}` };
}

// Dauerhafter Speicher (KV): überall gleich sichtbar, anders als der Zwischenspeicher je Rechenzentrum. Optional.
async function kvRead(env, key) {
  if (!env || !env.CACHE) return null;
  try {
    const r = await env.CACHE.getWithMetadata(key, "text");
    if (!r || r.value == null) return null;
    return { text: r.value, t: (r.metadata && r.metadata.t) || 0 };
  } catch (e) {
    return null;
  }
}
async function kvWrite(env, key, text) {
  if (!env || !env.CACHE) return;
  try {
    await env.CACHE.put(key, text, { expirationTtl: 86400, metadata: { t: Date.now() } });
  } catch (e) {}
}

async function ec(endpoint, url, env, ctx) {
  const plan = ecPlan(endpoint, url);
  if (plan.error) return plan.error;
  // Frische je Art: Live-Reihen werden im Hintergrund alle 5 Minuten erneuert, Prognosen alle 30
  const kv = await kvRead(env, plan.key);
  const window = plan.live ? 900 : plan.ttl;
  if (kv && Date.now() - kv.t < window * 1000) {
    return new Response(kv.text, { status: 200, headers: { ...JSON_HEADERS, "cache-control": `public, max-age=${Math.min(plan.ttl, 300)}` } });
  }
  const res = await cached(ctx, plan.key, plan.ttl, async () => {
    const up = await ecUpstream(plan.upstream);
    if (up.text) ctx.waitUntil(kvWrite(env, plan.key, up.text));
    // Fällt der Anbieter aus, lieber veraltete Daten als nichts
    if (up.error && kv) return { text: kv.text };
    return up;
  });
  return res;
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
  for (const t of types) {
    try {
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
  const gap = env.WARM_GAP_MS !== undefined ? Number(env.WARM_GAP_MS) : 20000;
  // KV erlaubt im kostenlosen Tarif nur 1000 Schreibvorgänge am Tag: Live-Reihen höchstens alle 10 Minuten, Prognosen alle 30, keine Sperr-Einträge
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
    jobs.push({ ...mk("public_power", { start: s, end: e }), minAge: 360 });
    jobs.push({ ...mk("cbpf", { start: s, end: e }), minAge: 360 });
  }
  for (const t of ["solar", "wind_onshore", "wind_offshore", "load"]) {
    // Dieselben Abfragen wie /fcnow (Day-Ahead, Ende einen Tag später), damit die App sie aus dem Speicher bekommt
    const fcDays = hour < 6 ? [[today, today], [yesterday, today]] : [[today, today]];
    for (const [s, e] of fcDays) {
      const e1 = new Date(Date.parse(e + "T00:00:00Z") + 86400000).toISOString().slice(0, 10);
      jobs.push({ ...mk("public_power_forecast", { start: s, end: e1, production_type: t, ftype: "day-ahead" }), minAge: 1140 });
    }
  }
  jobs.push({ ...mk("ren_share_forecast", {}), minAge: 1500 });
  let first = true;
  for (const j of jobs) {
    const plan = ecPlan(j.ep, j.u);
    if (plan.error) continue;
    const kv = await kvRead(env, plan.key);
    if (kv && Date.now() - kv.t < j.minAge * 1000) continue;
    if (!first) await sleep(gap);
    first = false;
    const up = await ecUpstream(plan.upstream);
    if (up.text) await kvWrite(env, plan.key, up.text);
  }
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
  const plan = await kvRead(env, "xb:plan");
  const phys = await kvRead(env, "xb:phys");
  const planOld = !plan || Date.now() - plan.t > 3000 * 1000;
  const physOld = !phys || Date.now() - phys.t > 480 * 1000;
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
    if (r) ctx.waitUntil(kvWrite(env, key, JSON.stringify(r)));
    return r || (kv ? JSON.parse(kv.text) : null);
  }
  const [plan, phys] = await Promise.all([get("xb:plan", false, 7200), get("xb:phys", true, 2400)]);
  if (!plan && !phys) return json({ error: "entsoe_unavailable" }, 502);
  const st = await kvRead(env, "xb:stat");
  return json({ plan, phys, stat: st ? xbStatSummary(st.text) : null });
}

// ---------------------------------------------------------------------------------------------
// Netz-Wegweiser: Statistik "Wann ist das Netz entspannt?" aus 2,5 Jahren Day-Ahead-Preisen.
// Der Preis dient als Messwert für die Netzlage (knapp = teuer, reichlich = billig), die App zeigt keine Beträge.
// Index = Stundenpreis / gleitender Mittelwert (Median der Tagesmittel ±45 Tage), damit Brennstoffpreise das Niveau nicht verzerren.
// Stufen: Index < 0,75 entlastet, > 1,25 angespannt, sonst normal. Gezählt je Tagestyp × Kalenderwoche × Stunde.
// Tagestypen: 0 Mo, 1 Di–Do, 2 Fr, 3 Sa, 4 So, 5 Feiertag, 6 Brückentag, 7 24./31.12. (5–7 ohne Jahreszeit).
// ---------------------------------------------------------------------------------------------
const WG_KEY = "wegweiser:v1";
const WG_LOCK = "wegweiser:lock";
const WG_LO = 0.75;
const WG_HI = 1.25;

function wgEaster(y) {
  const a = y % 19, b = Math.floor(y / 100), c = y % 100, d = Math.floor(b / 4), e = b % 4;
  const f = Math.floor((b + 8) / 25), g = Math.floor((b - f + 1) / 3), h = (19 * a + b - d - g + 15) % 30;
  const i = Math.floor(c / 4), k = c % 4, l = (32 + 2 * e + 2 * i - h - k) % 7;
  const m = Math.floor((a + 11 * h + 22 * l) / 451);
  const mo = Math.floor((h + l - 7 * m + 114) / 31), da = ((h + l - 7 * m + 114) % 31) + 1;
  return Math.floor(Date.UTC(y, mo - 1, da) / 86400000);
}
const wgHolCache = {};
function wgHolidays(y) {
  if (wgHolCache[y]) return wgHolCache[y];
  const dn = (m, d) => Math.floor(Date.UTC(y, m - 1, d) / 86400000);
  const e = wgEaster(y);
  const s = new Set([dn(1, 1), dn(5, 1), dn(10, 3), dn(10, 31), dn(12, 25), dn(12, 26), e - 2, e + 1, e + 39, e + 50]);
  wgHolCache[y] = s;
  return s;
}
function wgIsHoliday(dayNum) {
  const y = new Date(dayNum * 86400000).getUTCFullYear();
  return wgHolidays(y).has(dayNum);
}
function wgDayType(dayNum) {
  const dt = new Date(dayNum * 86400000);
  const m = dt.getUTCMonth() + 1, d = dt.getUTCDate();
  const wd = (dayNum + 4) % 7; // 0 = Sonntag
  if (m === 12 && (d === 24 || d === 31)) return 7;
  if (wgIsHoliday(dayNum)) return 5;
  if ((wd === 5 && wgIsHoliday(dayNum - 1)) || (wd === 1 && wgIsHoliday(dayNum + 1))) return 6;
  if (wd === 1) return 0;
  if (wd >= 2 && wd <= 4) return 1;
  if (wd === 5) return 2;
  if (wd === 6) return 3;
  return 4;
}
function wgBerlinOffset(ts) {
  const y = new Date(ts * 1000).getUTCFullYear();
  const lastSun = (mon0) => {
    const last = new Date(Date.UTC(y, mon0 + 1, 0));
    return Date.UTC(y, mon0, last.getUTCDate() - last.getUTCDay(), 1) / 1000;
  };
  return ts >= lastSun(2) && ts < lastSun(9) ? 2 : 1;
}
function wgB36(n, w) {
  return Math.max(0, Math.round(n)).toString(36).padStart(w, "0");
}

// Rohdaten in Vierteljahres-Stücken (je ein Energy-Charts-Abruf), einzeln im Speicher abgelegt. Reihenfolge: zuerst die Stücke, die
// zur aktuellen Jahreszeit passen, danach der Rest nach und nach. Fehlende Stücke zeigt die App als "keine Vergleichsdaten".
function wgChunks() {
  const today = berlinDate(0);
  const stop = berlinDate(2);
  const list = [];
  let y = 2024, m = 7;
  while (true) {
    const start = `${y}-${String(m).padStart(2, "0")}-01`;
    if (start > today) break;
    let y2 = y, m2 = m + 3;
    if (m2 > 12) { m2 -= 12; y2++; }
    const qend = `${y2}-${String(m2).padStart(2, "0")}-01`;
    list.push({ id: start, start, end: qend < stop ? qend : stop });
    y = y2; m = m2;
  }
  const doy = (iso) => (Date.parse(iso + "T00:00:00Z") - Date.parse(iso.slice(0, 4) + "-01-01T00:00:00Z")) / 86400000;
  const now = doy(today);
  const dist = (c) => {
    const mid = (doy(c.start) + 45 + 365) % 365;
    const d = Math.abs(mid - now);
    return Math.min(d, 365 - d);
  };
  list.sort((a, b) => dist(a) - dist(b));
  return list;
}

// Ein Stück holen: Stundenmittel je Ortszeit-Stunde als {k: Schlüssel, p: Preis in 0,1 EUR/MWh}.
async function wgFetchChunk(c) {
  const up = await ecUpstream(`https://api.energy-charts.info/price?bzn=DE-LU&start=${c.start}&end=${c.end}`);
  if (up.error) return null;
  let d;
  try { d = JSON.parse(up.text); } catch (e) { return null; }
  const us = d.unix_seconds || [], pr = d.price || [];
  const hours = new Map();
  for (let k = 0; k < us.length && k < pr.length; k++) {
    if (pr[k] === null || pr[k] === undefined) continue;
    const loc = us[k] + wgBerlinOffset(us[k]) * 3600;
    const key = Math.floor(loc / 86400) * 24 + Math.floor((loc % 86400) / 3600);
    const h = hours.get(key);
    if (h) { h[0] += pr[k]; h[1]++; } else hours.set(key, [pr[k], 1]);
  }
  if (hours.size < 24 * 20) return null;
  const keys = [], vals = [];
  for (const [key, v] of hours) { keys.push(key); vals.push(Math.round((v[0] / v[1]) * 10)); }
  return { e: c.end, k: keys, p: vals };
}

async function wegweiserBuild(chunks, fresh, total) {
  const hours = new Map(); // "dayNum*24+hour" -> [Summe, Anzahl]
  let got = 0;
  for (const ch of chunks) {
    for (let i = 0; i < ch.k.length; i++) {
      const h = hours.get(ch.k[i]);
      if (h) { h[0] += ch.p[i] / 10; h[1]++; } else hours.set(ch.k[i], [ch.p[i] / 10, 1]);
      got++;
    }
  }
  const iso = (ms) => new Date(ms).toISOString().slice(0, 10);
  if (got < 20 * 24) return { error: "zu wenig Daten (" + got + ")" };
  // Tage zusammenstellen
  const days = new Map(); // dayNum -> Float64Array(24) NaN
  for (const [key, v] of hours) {
    const dayNum = Math.floor(key / 24), hr = key - dayNum * 24;
    let a = days.get(dayNum);
    if (!a) { a = new Float64Array(24).fill(NaN); days.set(dayNum, a); }
    a[hr] = v[0] / v[1];
  }
  const mean = new Map();
  for (const [dn, a] of days) {
    let s = 0, n = 0;
    for (let h = 0; h < 24; h++) if (!Number.isNaN(a[h])) { s += a[h]; n++; }
    if (n >= 20) mean.set(dn, s / n);
  }
  const allMeans = [...mean.values()].sort((x, y) => x - y);
  const globalMed = allMeans[Math.floor(allMeans.length / 2)] || 80;
  const med = (dn) => {
    const v = [];
    for (let k = dn - 45; k <= dn + 45; k++) { const m = mean.get(k); if (m !== undefined) v.push(m); }
    if (v.length < 15) return Math.max(25, globalMed);
    v.sort((x, y) => x - y);
    return Math.max(25, v[Math.floor(v.length / 2)]);
  };
  const NB = [53, 53, 53, 53, 53, 1, 1, 1];
  const off = [];
  let tot = 0;
  for (let t = 0; t < 8; t++) { off.push(tot); tot += NB[t] * 24; }
  const cnt = new Uint16Array(tot * 3);
  const sum = new Float64Array(tot);
  const dayList = [...mean.keys()].sort((x, y) => x - y);
  const lastDay = dayList[dayList.length - 1];
  const mCache = new Map();
  for (const dn of dayList) {
    const m = med(dn);
    mCache.set(dn, m);
    const a = days.get(dn);
    const t = wgDayType(dn);
    let bin = 0;
    if (t < 5) {
      const y = new Date(dn * 86400000).getUTCFullYear();
      bin = Math.min(52, Math.floor((dn - Math.floor(Date.UTC(y, 0, 1) / 86400000)) / 7));
    }
    for (let h = 0; h < 24; h++) {
      if (Number.isNaN(a[h])) continue;
      const idx = a[h] / m;
      const lv = idx < WG_LO ? 0 : idx > WG_HI ? 2 : 1;
      const c = off[t] + bin * 24 + h;
      cnt[c * 3 + lv]++;
      sum[c] += idx;
    }
  }
  let out = "";
  for (let c = 0; c < tot; c++) {
    const n = cnt[c * 3] + cnt[c * 3 + 1] + cnt[c * 3 + 2];
    out += wgB36(Math.min(35, cnt[c * 3]), 1) + wgB36(Math.min(35, cnt[c * 3 + 1]), 1) + wgB36(Math.min(35, cnt[c * 3 + 2]), 1);
    out += n ? wgB36(Math.min(1295, Math.max(0, (sum[c] / n) * 100)), 2) : "00";
  }
  // letzte 21 Tage als Index in Prozent (zwei Zeichen je Stunde, "--" = fehlt)
  const recent = [];
  for (let dn = lastDay - 20; dn <= lastDay + 2; dn++) {
    const a = days.get(dn);
    if (!a) continue;
    const m = mCache.get(dn) || med(dn);
    let v = "";
    for (let h = 0; h < 24; h++) v += Number.isNaN(a[h]) ? "--" : wgB36(Math.min(1295, Math.max(0, (a[h] / m) * 100)), 2);
    recent.push({ d: iso(dn * 86400000), v });
  }
  return { text: JSON.stringify({ v: 1, built: Date.now(), c: fresh, n: total, lo: WG_LO, hi: WG_HI, m: Math.round(mCache.get(lastDay) || globalMed), d: out, r: recent }) };
}

async function wegweiserRefresh(env, force) {
  if (!env || !env.CACHE) return null;
  const cur = await kvRead(env, WG_KEY);
  let info = null;
  try { info = cur ? JSON.parse(cur.text) : null; } catch (e) {}
  const complete = info && info.c === info.n;
  if (!force && cur && complete && Date.now() - cur.t < 20 * 3600 * 1000) return cur.text;
  const lock = await kvRead(env, WG_LOCK);
  if (lock && Date.now() - lock.t < 4 * 60 * 1000) return cur ? cur.text : null;
  try { await env.CACHE.put(WG_LOCK, "1", { expirationTtl: 300, metadata: { t: Date.now() } }); } catch (e) {}
  const t0 = Date.now();
  const today = berlinDate(0);
  const list = wgChunks();
  const have = [];
  let fresh = 0;
  let changed = false;
  for (const c of list) {
    const key = "wegweiser:chunk:" + c.id;
    const kv = await kvRead(env, key);
    let data = null;
    if (kv) { try { data = JSON.parse(kv.text); } catch (e) {} }
    const stale = !data || data.e !== c.end || (c.end > today && Date.now() - kv.t > 20 * 3600 * 1000);
    if (stale && Date.now() - t0 < 30000) {
      const r = await wgFetchChunk(c);
      if (r) {
        try { await env.CACHE.put(key, JSON.stringify(r), { expirationTtl: 120 * 86400, metadata: { t: Date.now() } }); } catch (e) {}
        data = r;
        changed = true;
        fresh++;
      }
    } else if (!stale) fresh++;
    if (data) have.push(data);
  }
  if (!have.length) return cur ? cur.text : null;
  if (!changed && cur && info && info.c === fresh) return cur.text;
  const r = await wegweiserBuild(have, fresh, list.length);
  if (r.error) return cur ? cur.text : null;
  try { await env.CACHE.put(WG_KEY, r.text, { expirationTtl: 4 * 86400, metadata: { t: Date.now() } }); } catch (e) {}
  try { await env.CACHE.delete(WG_LOCK); } catch (e) {}
  return r.text;
}

async function wegweiser(env, ctx) {
  if (!env || !env.CACHE) return json({ error: "kein_speicher" }, 503);
  const cur = await kvRead(env, WG_KEY);
  if (cur) {
    ctx.waitUntil(wegweiserRefresh(env, false));
    return new Response(cur.text, { status: 200, headers: { ...JSON_HEADERS, "cache-control": "public, max-age=1800" } });
  }
  ctx.waitUntil(wegweiserRefresh(env, false)); // Aufbau im Hintergrund, die App fragt später erneut
  return json({ error: "wird_vorbereitet" }, 503);
}

export default {
  async scheduled(event, env, ctx) {
    // Lauf abwarten (Cron-Läufe dürfen länger dauern als nachlaufende Aufgaben)
    if (event && event.cron === "4-59/10 * * * *") await warmXb(env);
    else {
      await warm(env);
      await wegweiserRefresh(env, false);
    }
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
    if (url.pathname === "/wegweiser") return wegweiser(env, ctx);
    if (url.pathname.startsWith("/ec/")) return ec(url.pathname.slice(4), url, env, ctx);
    if (url.pathname === "/") return json({ ok: true, service: "solarprognose-api" });
    return json({ error: "not_found" }, 404);
  },
};
