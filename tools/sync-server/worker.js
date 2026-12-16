/**
 * G-Tarayıcı cihazlar arası eşitleme sunucusu (Cloudflare Worker + D1).
 *
 * Sunucu yalnızca şifreli kutuları saklar: yer imleri, parolalar, geçmiş ve profiller uygulamada, eşitleme
 * anahtarından türetilen anahtarla AES-256-GCM ile şifrelenir. Kayıt kimlikleri de anahtarlı özettir; sunucu hangi
 * siteye ait olduğunu, adresleri veya parolaları göremez. Sunucuda hiçbir anahtar yoktur.
 *
 * Bağlamalar / ayarlar:
 *   DB            (D1 bağlaması, zorunlu)  Tablolar ilk istekte kendiliğinden oluşturulur.
 *   MAX_ACCOUNTS  (düz, isteğe bağlı)      Bu sunucuda açılabilecek en fazla eşitleme hesabı. Varsayılan 3. Sunucu
 *                                          adresini bulan bir yabancının ücretsiz kotayı doldurmasını önler.
 *
 * Uç noktalar (hepsi "Authorization: Bearer <hesap>.<jeton>" ister; hesap 32, jeton 64 onaltılık karakterdir):
 *   PUT    /v1/account               Hesabı açar (varsa ve jeton aynıysa 200).
 *   GET    /v1/account               Hesap var mı, jeton doğru mu.
 *   DELETE /v1/account               Hesabı ve bütün kayıtlarını siler.
 *   GET    /v1/records?since=N       N'den sonra değişen kayıtlar (sıra numarasına göre, sayfa sayfa).
 *   POST   /v1/records               {records:[{c,id,d}]} kayıtları yazar; her yazım yeni bir sıra numarası alır.
 */

const ACCOUNT_RE = /^[0-9a-f]{32}$/;
const TOKEN_RE = /^[0-9a-f]{64}$/;
const COLLECTION_RE = /^[a-z]{1,8}$/;
const ID_RE = /^[A-Za-z0-9_-]{16,64}$/;
const MAX_BODY = 1024 * 1024;
const MAX_DATA = 64 * 1024;
const MAX_PUSH = 500;
const PAGE = 500;
const DEFAULT_MAX_ACCOUNTS = 3;

let schemaReady = false;

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (request.method === "GET" && url.pathname === "/") return json({ ok: true, service: "gtarayici-sync" });
    if (!env.DB) return json({ error: "no_database" }, 500);
    if (!url.pathname.startsWith("/v1/")) return json({ error: "not_found" }, 404);

    const auth = parseAuth(request.headers.get("Authorization"));
    if (!auth) return json({ error: "unauthorized" }, 401);
    await ensureSchema(env.DB);

    try {
      if (url.pathname === "/v1/account") {
        if (request.method === "PUT") return await createAccount(env, auth);
        const account = await checkAccount(env.DB, auth);
        if (account instanceof Response) return account;
        if (request.method === "GET") return json({ ok: true, seq: account.seq });
        if (request.method === "DELETE") {
          await env.DB.batch([
            env.DB.prepare("DELETE FROM records WHERE account = ?").bind(auth.account),
            env.DB.prepare("DELETE FROM accounts WHERE id = ?").bind(auth.account),
          ]);
          return json({ ok: true });
        }
        return json({ error: "method" }, 405);
      }
      if (url.pathname === "/v1/records") {
        const account = await checkAccount(env.DB, auth);
        if (account instanceof Response) return account;
        if (request.method === "GET") return await pull(env.DB, auth.account, url);
        if (request.method === "POST") return await push(env.DB, auth.account, request);
        return json({ error: "method" }, 405);
      }
    } catch (e) {
      return json({ error: "server", message: String(e && e.message || e).slice(0, 200) }, 500);
    }
    return json({ error: "not_found" }, 404);
  },
};

async function ensureSchema(db) {
  if (schemaReady) return;
  await db.batch([
    db.prepare("CREATE TABLE IF NOT EXISTS accounts (id TEXT PRIMARY KEY, token_hash TEXT NOT NULL, seq INTEGER NOT NULL DEFAULT 0, created INTEGER NOT NULL)"),
    db.prepare("CREATE TABLE IF NOT EXISTS records (account TEXT NOT NULL, c TEXT NOT NULL, id TEXT NOT NULL, data TEXT NOT NULL, seq INTEGER NOT NULL, PRIMARY KEY (account, c, id))"),
    db.prepare("CREATE INDEX IF NOT EXISTS records_seq ON records (account, seq)"),
  ]);
  schemaReady = true;
}

function parseAuth(header) {
  const match = /^Bearer ([0-9a-f]{32})\.([0-9a-f]{64})$/.exec(header || "");
  if (!match || !ACCOUNT_RE.test(match[1]) || !TOKEN_RE.test(match[2])) return null;
  return { account: match[1], token: match[2] };
}

async function createAccount(env, auth) {
  const hash = await sha256(auth.token);
  const existing = await env.DB.prepare("SELECT token_hash, seq FROM accounts WHERE id = ?").bind(auth.account).first();
  if (existing) {
    return sameText(existing.token_hash, hash) ? json({ ok: true, seq: existing.seq }) : json({ error: "conflict" }, 409);
  }
  const limit = Number(env.MAX_ACCOUNTS) > 0 ? Number(env.MAX_ACCOUNTS) : DEFAULT_MAX_ACCOUNTS;
  const count = await env.DB.prepare("SELECT COUNT(*) AS n FROM accounts").first();
  if ((count?.n ?? 0) >= limit) return json({ error: "full" }, 403);
  await env.DB.prepare("INSERT INTO accounts (id, token_hash, seq, created) VALUES (?, ?, 0, ?)").bind(auth.account, hash, Date.now()).run();
  return json({ ok: true, seq: 0 }, 201);
}

async function checkAccount(db, auth) {
  const row = await db.prepare("SELECT token_hash, seq FROM accounts WHERE id = ?").bind(auth.account).first();
  if (!row) return json({ error: "no_account" }, 404);
  if (!sameText(row.token_hash, await sha256(auth.token))) return json({ error: "unauthorized" }, 401);
  return row;
}

async function pull(db, account, url) {
  const since = Math.max(0, Math.floor(Number(url.searchParams.get("since")) || 0));
  const limit = Math.min(PAGE, Math.max(1, Math.floor(Number(url.searchParams.get("limit")) || PAGE)));
  const { results } = await db
    .prepare("SELECT c, id, data, seq FROM records WHERE account = ? AND seq > ? ORDER BY seq LIMIT ?")
    .bind(account, since, limit + 1)
    .all();
  const more = results.length > limit;
  const page = more ? results.slice(0, limit) : results;
  const last = page.length ? page[page.length - 1].seq : since;
  return json({ records: page.map((r) => ({ c: r.c, id: r.id, d: r.data, s: r.seq })), more, seq: last });
}

async function push(db, account, request) {
  if (Number(request.headers.get("Content-Length") || 0) > MAX_BODY) return json({ error: "too_large" }, 413);
  const text = await request.text();
  if (text.length > MAX_BODY) return json({ error: "too_large" }, 413);
  let body;
  try {
    body = JSON.parse(text);
  } catch {
    return json({ error: "bad_json" }, 400);
  }
  const records = Array.isArray(body?.records) ? body.records : null;
  if (!records || records.length === 0 || records.length > MAX_PUSH) return json({ error: "bad_records" }, 400);
  for (const r of records) {
    if (!r || !COLLECTION_RE.test(r.c) || !ID_RE.test(r.id) || typeof r.d !== "string" || r.d.length === 0 || r.d.length > MAX_DATA) {
      return json({ error: "bad_record" }, 400);
    }
  }
  const n = records.length;
  // Hepsi tek işlemde: sayaç n artar, her kayıt sayaçtan geriye doğru kendi sıra numarasını alır.
  const statements = [db.prepare("UPDATE accounts SET seq = seq + ? WHERE id = ?").bind(n, account)];
  records.forEach((r, i) => {
    statements.push(
      db
        .prepare(
          "INSERT INTO records (account, c, id, data, seq) VALUES (?, ?, ?, ?, (SELECT seq FROM accounts WHERE id = ?) - ?) " +
            "ON CONFLICT (account, c, id) DO UPDATE SET data = excluded.data, seq = excluded.seq",
        )
        .bind(account, r.c, r.id, r.d, account, n - 1 - i),
    );
  });
  statements.push(db.prepare("SELECT seq FROM accounts WHERE id = ?").bind(account));
  const results = await db.batch(statements);
  const seq = results[results.length - 1].results?.[0]?.seq ?? 0;
  return json({ ok: true, seq });
}

async function sha256(text) {
  const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(text));
  return [...new Uint8Array(digest)].map((b) => b.toString(16).padStart(2, "0")).join("");
}

function sameText(a, b) {
  if (typeof a !== "string" || typeof b !== "string" || a.length !== b.length) return false;
  let diff = 0;
  for (let i = 0; i < a.length; i++) diff |= a.charCodeAt(i) ^ b.charCodeAt(i);
  return diff === 0;
}

function json(value, status = 200) {
  return new Response(JSON.stringify(value), { status, headers: { "Content-Type": "application/json; charset=utf-8" } });
}

export const __test = { reset: () => { schemaReady = false; } };
