// Lokaler Test mit nachgebautem Cache und Anbieter. Aufruf: node worker/test/test.mjs
import assert from "node:assert/strict";

// --- Mock: Cache API und fetch zum Anbieter
const store = new Map();
globalThis.caches = {
  default: {
    async match(req) {
      const r = store.get(req.url);
      return r ? r.clone() : undefined;
    },
    async put(req, res) {
      store.set(req.url, res);
    },
  },
};
const upstreamCalls = [];
let upstreamStatus = 200;
globalThis.fetch = async (url) => {
  upstreamCalls.push(String(url));
  if (upstreamStatus !== 200) return new Response("nope", { status: upstreamStatus });
  return new Response(JSON.stringify({ ok: true, from: String(url).includes("geocoding") ? "geo" : "forecast" }), { status: 200 });
};

const { default: worker } = await import("../src/index.js");
const pending = [];
const ctx = { waitUntil: (p) => pending.push(p) };
const env = { OPEN_METEO_API_KEY: "KEY123", APP_TOKEN: "geheim" };
const call = async (path, headers = { "x-app-token": "geheim" }, e = env, method = "GET") => {
  const res = await worker.fetch(new Request("https://solar-api.example" + path, { method, headers }), e, ctx);
  await Promise.all(pending.splice(0));
  return res;
};

// 1. Gültiger Abruf, Parameter gerundet, Schlüssel nur Richtung Anbieter
let r = await call("/forecast?latitude=52.8234&longitude=8.0456&tilt=35.4&azimuth=-10");
assert.equal(r.status, 200);
assert.equal(upstreamCalls.length, 1);
assert.match(upstreamCalls[0], /^https:\/\/customer-api\.open-meteo\.com\/v1\/forecast\?latitude=52\.82&longitude=8\.05&/);
assert.match(upstreamCalls[0], /tilt=35&azimuth=-10&forecast_days=7&past_days=2&timezone=auto&apikey=KEY123$/);
assert.ok(!(await r.text()).includes("KEY123"));

// 2. Zweiter Abruf aus dem Zwischenspeicher, auch bei leicht anderen Koordinaten
r = await call("/forecast?latitude=52.8201&longitude=8.0451&tilt=35&azimuth=-10");
assert.equal(r.status, 200);
assert.equal(upstreamCalls.length, 1, "kein neuer Abruf beim Anbieter");

// 3. Ungültige Eingaben
for (const q of [
  "/forecast?latitude=abc&longitude=8&tilt=35&azimuth=0",
  "/forecast?latitude=52&longitude=8&tilt=35",
  "/forecast?latitude=95&longitude=8&tilt=35&azimuth=0",
  "/forecast?latitude=52&longitude=200&tilt=35&azimuth=0",
  "/forecast?latitude=52&longitude=8&tilt=120&azimuth=0",
  "/forecast?latitude=52&longitude=8&tilt=35&azimuth=400",
  "/forecast?latitude=&longitude=8&tilt=35&azimuth=0",
]) {
  r = await call(q);
  assert.equal(r.status, 400, q);
}
assert.equal(upstreamCalls.length, 1);

// 4. Zugangscode
r = await call("/forecast?latitude=52&longitude=8&tilt=35&azimuth=0", {});
assert.equal(r.status, 401);
r = await call("/forecast?latitude=52&longitude=8&tilt=35&azimuth=0", { "x-app-token": "falsch" });
assert.equal(r.status, 401);
r = await call("/forecast?latitude=52&longitude=8&tilt=35&azimuth=0", {}, { OPEN_METEO_API_KEY: "KEY123" });
assert.equal(r.status, 200, "ohne APP_TOKEN-Secret ist kein Code nötig");

// 5. Ortssuche: Länge, Kodierung, Zwischenspeicher
r = await call("/search?name=a");
assert.equal(r.status, 400);
const before = upstreamCalls.length;
r = await call("/search?name=" + encodeURIComponent("Cappeln (Oldenburg)"));
assert.equal(r.status, 200);
assert.match(upstreamCalls.at(-1), /customer-geocoding-api\.open-meteo\.com\/v1\/search\?name=Cappeln%20\(Oldenburg\)&count=8&language=de&format=json&apikey=KEY123$/);
r = await call("/search?name=" + encodeURIComponent("CAPPELN (oldenburg)"));
assert.equal(upstreamCalls.length, before + 1, "Groß-/Kleinschreibung teilt sich den Zwischenspeicher");

// 6. Fehler beim Anbieter werden nicht zwischengespeichert
upstreamStatus = 429;
r = await call("/forecast?latitude=10&longitude=10&tilt=20&azimuth=0");
assert.equal(r.status, 502);
upstreamStatus = 200;
r = await call("/forecast?latitude=10&longitude=10&tilt=20&azimuth=0");
assert.equal(r.status, 200);

// 7. Sonstiges
assert.equal((await call("/forecast?latitude=1&longitude=1&tilt=1&azimuth=1", { "x-app-token": "geheim" }, env, "POST")).status, 405);
assert.equal((await call("/irgendwas")).status, 404);

// 8. Ohne Schlüssel: kostenlose Hosts, kein apikey
const n0 = upstreamCalls.length;
r = await call("/forecast?latitude=30&longitude=30&tilt=30&azimuth=0", {}, {});
assert.equal(r.status, 200);
assert.match(upstreamCalls[n0], /^https:\/\/api\.open-meteo\.com\/v1\/forecast\?latitude=30&longitude=30&/);
assert.ok(!upstreamCalls[n0].includes("apikey"));
r = await call("/search?name=Hannover", {}, {});
assert.match(upstreamCalls.at(-1), /^https:\/\/geocoding-api\.open-meteo\.com\/v1\/search\?name=Hannover&count=8&language=de&format=json$/);

// 9. Jahreswerte (PVGIS): Prüfung, Rundung, Zwischenspeicher
let n1 = upstreamCalls.length;
r = await call("/yearly?latitude=52.8234&longitude=8.0456&tilt=35.4&azimuth=-10&loss=15.2");
assert.equal(r.status, 200);
assert.equal(upstreamCalls[n1], "https://re.jrc.ec.europa.eu/api/v5_3/PVcalc?lat=52.82&lon=8.05&peakpower=1&loss=15&angle=35&aspect=-10&outputformat=json");
r = await call("/yearly?latitude=52.8201&longitude=8.0451&tilt=35&azimuth=-10&loss=15");
assert.equal(upstreamCalls.length, n1 + 1, "Jahreswerte kommen aus dem Zwischenspeicher");
for (const q of [
  "/yearly?latitude=52&longitude=8&tilt=35&azimuth=0",
  "/yearly?latitude=52&longitude=8&tilt=35&azimuth=0&loss=80",
  "/yearly?latitude=99&longitude=8&tilt=35&azimuth=0&loss=14",
  "/yearly?latitude=52&longitude=8&tilt=95&azimuth=0&loss=14",
]) {
  r = await call(q);
  assert.equal(r.status, 400, q);
}

// 10. Börsenpreise: nur erlaubte Zonen, Datumsbereich, Zwischenspeicher
n1 = upstreamCalls.length;
r = await call("/prices?bzn=DE-LU");
assert.equal(r.status, 200);
assert.match(upstreamCalls[n1], /^https:\/\/api\.energy-charts\.info\/price\?bzn=DE-LU&start=\d{4}-\d{2}-\d{2}&end=\d{4}-\d{2}-\d{2}$/);
r = await call("/prices");
assert.equal(upstreamCalls.length, n1 + 1, "Preise kommen aus dem Zwischenspeicher");
r = await call("/prices?bzn=XX%26evil");
assert.equal(r.status, 400);

// 11. Strommix (Energy-Charts): nur erlaubte Abrufe, feste Parameter, Zwischenspeicher
n1 = upstreamCalls.length;
r = await call("/ec/public_power?start=2026-11-01&end=2026-11-26&country=fr&evil=1");
assert.equal(r.status, 200);
assert.equal(upstreamCalls[n1], "https://api.energy-charts.info/public_power?country=de&start=2026-11-01&end=2026-11-26");
r = await call("/ec/public_power?start=2026-11-01&end=2026-11-26");
assert.equal(upstreamCalls.length, n1 + 1, "Strommix kommt aus dem Zwischenspeicher");
r = await call("/ec/public_power_forecast?production_type=wind_onshore&start=2026-11-26&end=2026-11-26&forecast_type=day-ahead");
assert.equal(upstreamCalls.at(-1), "https://api.energy-charts.info/public_power_forecast?country=de&start=2026-11-26&end=2026-11-26&production_type=wind_onshore&forecast_type=current");
r = await call("/ec/ren_share_forecast");
assert.equal(upstreamCalls.at(-1), "https://api.energy-charts.info/ren_share_forecast?country=de");
for (const q of [
  "/ec/price?start=2026-11-01&end=2026-11-02",
  "/ec/public_power",
  "/ec/public_power?start=2026-11-01",
  "/ec/public_power?start=2026-11-30&end=2026-11-01",
  "/ec/public_power?start=2020-01-01&end=2026-11-01",
  "/ec/public_power_forecast?production_type=gas&start=2026-11-26&end=2026-11-26",
  "/ec/public_power_forecast?start=2026-11-26&end=2026-11-26",
]) {
  r = await call(q);
  assert.ok(r.status === 400 || r.status === 404, q + " -> " + r.status);
}

// 12. KV-Speicher und Hintergrundlauf
const kvStore = new Map();
const kv = {
  async getWithMetadata(k) { const e = kvStore.get(k); return e ? { value: e.v, metadata: e.m } : { value: null, metadata: null }; },
  async put(k, v, o) { kvStore.set(k, { v, m: o.metadata }); },
};
const envKv = { ...env, CACHE: kv, WARM_GAP_MS: "0" };
let nK = upstreamCalls.length;
await worker.scheduled({}, envKv, ctx);
await Promise.all(pending.splice(0));
const warmCalls = upstreamCalls.slice(nK);
assert.ok(warmCalls.some((u) => u.includes("public_power?")), "Hintergrundlauf holt den Strommix");
assert.ok(warmCalls.some((u) => u.includes("cbpf")), "… die Flüsse");
for (const t of ["solar", "wind_onshore", "wind_offshore", "load"]) assert.ok(warmCalls.some((u) => u.includes("production_type=" + t)), "… Prognose " + t);
assert.ok(warmCalls.some((u) => u.includes("ren_share_forecast")));
// App-Abruf danach: aus dem KV, ohne neuen Abruf beim Anbieter
const today = new Intl.DateTimeFormat("en-CA", { timeZone: "Europe/Berlin" }).format(new Date());
nK = upstreamCalls.length;
const berlinHour = Number(new Intl.DateTimeFormat("en-GB", { timeZone: "Europe/Berlin", hour: "2-digit", hour12: false }).format(new Date()));
const yest = new Intl.DateTimeFormat("en-CA", { timeZone: "Europe/Berlin" }).format(new Date(Date.now() - 86400000));
const fcStart = berlinHour < 6 ? yest : today; // nachts holt der Hintergrundlauf die Prognose für gestern bis heute
const tomorrow = new Date(Date.parse(today + "T00:00:00Z") + 86400000).toISOString().slice(0, 10);
r = await call(`/ec/public_power_forecast?production_type=load&start=${fcStart}&end=${tomorrow}&ftype=day-ahead`, { "x-app-token": "geheim" }, envKv);
assert.equal(r.status, 200);
assert.equal(upstreamCalls.length, nK, "Antwort kommt aus dem dauerhaften Speicher");
// zweiter Lauf sofort danach: alles frisch, keine neuen Abrufe
nK = upstreamCalls.length;
await worker.scheduled({}, envKv, ctx);
await Promise.all(pending.splice(0));
assert.equal(upstreamCalls.length, nK, "frische Reihen werden nicht neu geholt");
// Ohne KV bleibt alles wie vorher
await worker.scheduled({}, env, ctx);

// Ausfall von Energy-Charts: Preise aus aWATTar, Strommix aus ENTSO-E
const h0 = Math.floor(Date.now() / 3600000) * 3600;
const iso = (sec) => new Date(sec * 1000).toISOString().slice(0, 16) + "Z";
const series = (extra, v) => `<TimeSeries>${extra}<Period><timeInterval><start>${iso(h0 - 7200)}</start><end>${iso(h0 - 3600)}</end></timeInterval><resolution>PT15M</resolution><Point><position>1</position><quantity>${v}</quantity></Point></Period></TimeSeries>`;
let awCalls = 0;
globalThis.fetch = async (url) => {
  const u = String(url);
  if (u.includes("awattar")) { awCalls++; return new Response(JSON.stringify({ data: [{ start_timestamp: h0 * 1000, end_timestamp: (h0 + 3600) * 1000, marketprice: 42 }] })); }
  if (u.includes("documentType=A75")) return new Response(series("<psrType>B19</psrType>", 30000) + series("<outBiddingZone_Domain.mRID>x</outBiddingZone_Domain.mRID><psrType>B10</psrType>", 500));
  if (u.includes("documentType=A65")) return new Response(series("", 57000));
  return new Response("down", { status: 503 });
};
kvStore.clear();
const plain = new Map();
const envAlt = { ...env, ENTSOE_TOKEN: "T", CACHE: {
  async get(k) { return plain.get(k) ?? null; },
  async put(k, v) { plain.set(k, v); },
}, WARM_GAP_MS: "0" };
await worker.scheduled({ cron: "*/10 * * * *" }, envAlt, ctx); // leert den Zwischenstand aus den Tests davor
const awCron = "0,5,10,15 11,12 * * *";
await worker.scheduled({ cron: awCron, scheduledTime: Date.UTC(2026, 11, 30, 11, 0) }, envAlt, ctx);
assert.equal(awCalls, 0, "12 Uhr deutscher Zeit: kein Abruf");
await worker.scheduled({ cron: awCron, scheduledTime: Date.UTC(2026, 11, 30, 12, 5) }, envAlt, ctx);
assert.equal(awCalls, 1, "13:05 Uhr: Abruf");
await worker.scheduled({ cron: "0,30 12,13 * * *", scheduledTime: Date.UTC(2026, 11, 30, 12, 30) }, envAlt, ctx);
assert.equal(awCalls, 1, "13:30 Uhr: kein Abruf");
await worker.scheduled({ cron: "0,30 12,13 * * *", scheduledTime: Date.UTC(2026, 11, 30, 13, 30) }, envAlt, ctx);
assert.equal(awCalls, 2, "14:30 Uhr: Abruf");
store.clear();
r = await call("/prices?bzn=DE-LU", { "x-app-token": "geheim" }, envAlt);
assert.equal(r.status, 200);
let body = await r.json();
assert.equal(body.price.filter((x) => x === 42).length, 4);
assert.equal(awCalls, 2, "Anfragen der App lösen keinen aWATTar-Abruf aus");
store.clear();
const dayOfH = new Intl.DateTimeFormat("en-CA", { timeZone: "Europe/Berlin" }).format(new Date((h0 - 7200) * 1000));
r = await call(`/ec/public_power?start=${dayOfH}&end=${today}`, { "x-app-token": "geheim" }, envAlt);
assert.equal(r.status, 200);
body = await r.json();
assert.equal(body.unix_seconds.length, 4);
const by = Object.fromEntries(body.production_types.map((x) => [x.name, x.data]));
assert.deepEqual(by["Wind onshore"], [30000, 30000, 30000, 30000]);
assert.equal(by["Load"][3], 57000);
assert.equal(by["Hydro pumped storage consumption"][0], 500);

// Energy-Charts antwortet mit 200, aber altem Stand: ENTSO-E gewinnt
const altFetch = globalThis.fetch;
globalThis.fetch = async (url) => {
  if (String(url).includes("energy-charts")) return new Response(JSON.stringify({ unix_seconds: [h0 - 3 * 86400], production_types: ["Load", "Wind onshore", "Wind offshore"].map((name) => ({ name, data: [1] })) }));
  return altFetch(url);
};
store.clear();
const day3 = new Intl.DateTimeFormat("en-CA", { timeZone: "Europe/Berlin" }).format(new Date(Date.now() - 3 * 86400000));
const series0 = series;
// Offshore-Reihe ergänzen, damit die Ersatzreihe vollständig ist
globalThis.fetch = ((f) => async (url) => String(url).includes("documentType=A75") ? new Response(series0("<psrType>B19</psrType>", 30000) + series0("<psrType>B18</psrType>", 5000)) : f(url))(globalThis.fetch);
r = await call(`/ec/public_power?start=${day3}&end=${today}`, { "x-app-token": "geheim" }, envAlt);
body = await r.json();
assert.equal(body.source, "ENTSO-E Transparency Platform");

// Wind reicht weniger weit als die Last: Reihe endet beim letzten Wind-Wert, keine leeren Enden
globalThis.fetch = ((f) => async (url) => String(url).includes("documentType=A75") ? new Response(series0("<psrType>B19</psrType>", 30000).replace(/<end>[^<]+<\/end>/, `<end>${new Date((h0 - 1800) * 1000).toISOString().slice(0, 16)}Z</end>`)) : f(url))(globalThis.fetch);
store.clear();
r = await call(`/ec/public_power?start=${day3}&end=${dayOfH}`, { "x-app-token": "geheim" }, envAlt);
body = await r.json();
assert.ok(body.production_types.find((x) => x.name === "Wind onshore").data.every((v) => v !== null));

// fill=1: fehlender Wind kommt aus der Prognose und ist gekennzeichnet
globalThis.fetch = ((f) => async (url) => {
  const u = String(url);
  if (u.includes("documentType=A69")) return new Response(series0("<psrType>B19</psrType>", 22000));
  if (u.includes("documentType=A75")) return new Response(series0("<psrType>B14</psrType>", 100));
  return f(url);
})(globalThis.fetch);
store.clear(); plain.clear();
r = await call(`/ec/public_power?start=${day3}&end=${dayOfH}&fill=1`, { "x-app-token": "geheim" }, envAlt);
body = await r.json();
assert.equal(body.production_types.find((x) => x.name === "Wind onshore").data[0], 22000);
assert.ok(body.forecast_from > 0);

console.log("Alle Worker-Tests bestanden");
