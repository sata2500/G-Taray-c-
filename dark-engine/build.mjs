#!/usr/bin/env node
/*
 * Karartma motorunu üretir: app/src/main/assets/extensions/dark/
 *
 *   cd dark-engine && npm install && node build.mjs
 *
 * Renk dönüşümü ve siteye özel düzeltmeler Dark Reader'ın (MIT, Dark Reader Ltd.) aşağıdaki sürümünün değiştirilmemiş
 * kaynağından gelir; ayarlar, logo düzeltmesi ve uygulama köprüsü src/ klasöründedir. Çıktı küçültülmez.
 */
import { build } from "esbuild";
import { execFileSync } from "node:child_process";
import { createHash } from "node:crypto";
import { cpSync, existsSync, mkdirSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const UPSTREAM = "4.9.135";
const here = dirname(fileURLToPath(import.meta.url));
const cache = join(here, ".upstream");
const root = join(cache, `darkreader-${UPSTREAM}`);
const out = resolve(here, "../app/src/main/assets/extensions/dark");

if (!existsSync(root)) {
  mkdirSync(cache, { recursive: true });
  const tar = join(cache, "darkreader.tar.gz");
  execFileSync("curl", ["-fsSL", "-o", tar, `https://codeload.github.com/darkreader/darkreader/tar.gz/refs/tags/v${UPSTREAM}`]);
  execFileSync("tar", ["xzf", tar, "-C", cache]);
}

rmSync(out, { recursive: true, force: true });
mkdirSync(out, { recursive: true });
const flag = (value) => JSON.stringify(value);
await build({
  entryPoints: { arka: join(here, "src/arka.ts"), sayfa: join(here, "src/sayfa.ts") },
  outdir: out,
  bundle: true,
  format: "iife",
  target: "firefox140",
  charset: "utf8",
  tsconfigRaw: {},
  alias: { "@dr": join(root, "src"), "@plus": join(root, "src/stubs"), background: join(root, "src/background") },
  loader: { ".config": "text" },
  define: {
    __DEBUG__: flag(false), __TEST__: flag(false), __PLUS__: flag(false), __WATCH__: flag(false), __LOG__: flag(false), __PORT__: flag(0),
    __CHROMIUM_MV2__: flag(false), __CHROMIUM_MV3__: flag(false), __FIREFOX_MV2__: flag(true), __THUNDERBIRD__: flag(false),
  },
  legalComments: "inline",
  logLevel: "warning",
});
cpSync(join(root, "LICENSE"), join(out, "LICENSE-DarkReader.txt"));

// Yerleşik parça yalnızca sürümü değişince yeniden yüklenir: sürüm içerikten türetilir.
const manifest = JSON.parse(readFileSync(join(here, "src/manifest.json"), "utf8"));
const hash = createHash("sha256");
for (const file of ["arka.js", "sayfa.js"]) hash.update(readFileSync(join(out, file)));
manifest.version = `1.0.${hash.digest().readUInt32BE(0) % 1_000_000_000}`;
writeFileSync(join(out, "manifest.json"), JSON.stringify(manifest, null, 2) + "\n");
console.log(`Karartma motoru hazır (Dark Reader ${UPSTREAM})`);
