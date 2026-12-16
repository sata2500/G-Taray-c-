// Eşitleme sunucusu denetimleri: `node test.mjs` (Node 22+; D1 yerine Node'un kendi SQLite'ı kullanılır).
import { DatabaseSync } from "node:sqlite";
import worker, { __test } from "./worker.js";

function fakeD1() {
  const sqlite = new DatabaseSync(":memory:");
  const statement = (sql, params = []) => ({
    sql,
    params,
    bind: (...values) => statement(sql, values),
    first: async () => sqlite.prepare(sql).get(...params) ?? null,
    all: async () => ({ results: sqlite.prepare(sql).all(...params) }),
    run: async () => { sqlite.prepare(sql).run(...params); return { success: true }; },
    exec() { return /^\s*SELECT/i.test(sql) ? { results: sqlite.prepare(sql).all(...params) } : (sqlite.prepare(sql).run(...params), { results: [] }); },
  });
  return {
    prepare: (sql) => statement(sql),
    batch: async (statements) => {
      sqlite.exec("BEGIN");
      try {
        const out = statements.map((s) => s.exec());
        sqlite.exec("COMMIT");
        return out;
      } catch (e) {
        sqlite.exec("ROLLBACK");
        throw e;
      }
    },
  };
}

const assert = (ok, msg) => { if (!ok) { console.error("BAŞARISIZ:", msg); process.exit(1); } };
const hex = (n, c) => c.repeat(n);
const A = { account: hex(32, "a"), token: hex(64, "1") };
const B = { account: hex(32, "b"), token: hex(64, "2") };
const env = { DB: fakeD1(), MAX_ACCOUNTS: "2" };
__test.reset();

const call = (method, path, who, body) => worker.fetch(new Request("https://sync.example" + path, {
  method,
  headers: who ? { Authorization: `Bearer ${who.account}.${who.token}`, "Content-Type": "application/json" } : {},
  body: body === undefined ? undefined : typeof body === "string" ? body : JSON.stringify(body),
}), env);

assert((await call("GET", "/")).status === 200, "kök adres sağlık yanıtı vermeli");
assert((await call("GET", "/v1/records")).status === 401, "anahtarsız istek reddedilmeli");
assert((await call("GET", "/v1/account", A)).status === 404, "açılmamış hesap 404 dönmeli");
assert((await call("PUT", "/v1/account", A)).status === 201, "hesap açılmalı");
assert((await call("PUT", "/v1/account", A)).status === 200, "aynı jetonla tekrar açmak sorun olmamalı");
assert((await call("PUT", "/v1/account", { ...A, token: hex(64, "9") })).status === 409, "başka jetonla aynı hesap alınamamalı");
assert((await call("GET", "/v1/records", { ...A, token: hex(64, "9") })).status === 401, "yanlış jeton reddedilmeli");

const id = (n) => `rec${String(n).padStart(13, "0")}`;
let r = await call("POST", "/v1/records", A, { records: [{ c: "b", id: id(1), d: "kutu1" }, { c: "b", id: id(2), d: "kutu2" }] });
assert(r.status === 200 && (await r.json()).seq === 2, "iki kayıt yazılıp sayaç 2 olmalı");
r = await call("POST", "/v1/records", A, { records: [{ c: "b", id: id(1), d: "kutu1-yeni" }] });
assert((await r.json()).seq === 3, "güncelleme yeni sıra numarası almalı");

let page = await (await call("GET", "/v1/records?since=0", A)).json();
assert(page.records.length === 2 && page.records[0].id === id(2) && page.records[1].d === "kutu1-yeni" && page.seq === 3, "çekme sıraya göre son halleri vermeli");
page = await (await call("GET", "/v1/records?since=2", A)).json();
assert(page.records.length === 1 && page.records[0].s === 3, "since sonrası yalnızca yeni değişiklikler gelmeli");

const many = Array.from({ length: 450 }, (_, i) => ({ c: "h", id: id(100 + i), d: "x" }));
await call("POST", "/v1/records", A, { records: many });
await call("POST", "/v1/records", A, { records: Array.from({ length: 200 }, (_, i) => ({ c: "h", id: id(1000 + i), d: "y" })) });
page = await (await call("GET", "/v1/records?since=0", A)).json();
assert(page.records.length === 500 && page.more === true, "sayfalama 500'de kesmeli");
const rest = await (await call("GET", `/v1/records?since=${page.seq}`, A)).json();
assert(page.records.length + rest.records.length === 652 && rest.more === false, "iki sayfa bütün kayıtları vermeli");

assert((await call("POST", "/v1/records", A, "{bozuk")).status === 400, "bozuk JSON reddedilmeli");
assert((await call("POST", "/v1/records", A, { records: [{ c: "B!", id: id(1), d: "x" }] })).status === 400, "geçersiz koleksiyon reddedilmeli");
assert((await call("POST", "/v1/records", A, { records: [{ c: "b", id: "kisa", d: "x" }] })).status === 400, "geçersiz kimlik reddedilmeli");
assert((await call("POST", "/v1/records", A, { records: [{ c: "b", id: id(1), d: "x".repeat(70000) }] })).status === 400, "çok büyük kayıt reddedilmeli");
assert((await call("POST", "/v1/records", A, { records: many.concat(many) })).status === 400, "tek seferde 500'den fazla kayıt reddedilmeli");

assert((await call("GET", "/v1/records", B)).status === 404, "başka hesap ilk hesabın kayıtlarını görmemeli");
assert((await call("PUT", "/v1/account", B)).status === 201, "ikinci hesap açılmalı");
page = await (await call("GET", "/v1/records?since=0", B)).json();
assert(page.records.length === 0, "hesaplar birbirinden ayrı olmalı");
assert((await call("PUT", "/v1/account", { account: hex(32, "c"), token: hex(64, "3") })).status === 403, "hesap sınırı aşılmamalı");

assert((await call("DELETE", "/v1/account", A)).status === 200, "hesap silinebilmeli");
assert((await call("GET", "/v1/account", A)).status === 404, "silinen hesap kalmamalı");
assert((await call("PUT", "/v1/account", A)).status === 201, "silinen hesap yeniden açılabilmeli");
page = await (await call("GET", "/v1/records?since=0", A)).json();
assert(page.records.length === 0, "silinen hesabın kayıtları gitmiş olmalı");

assert((await worker.fetch(new Request("https://sync.example/v1/account"), {})).status === 500, "D1 bağlı değilse açık hata vermeli");
console.log("eşitleme sunucusu denetimleri: hepsi geçti");
