#!/usr/bin/env python3
"""Reflex dosya taramasının imza listesini derler.

Kullanım: zararli-listesi.py CIKTI.bin --clamav KLASOR --karma full-hash-sha256-*.txt --takip ioc.yaml samples.csv

Kaynaklar: ClamAV veritabanı (GPL-2.0), malicious-hash (MIT; MalwareBazaar, URLhaus, AlienVault), stalkerware-indicators (CC BY).
Dosya (büyük uçlu): "GTZ1" · u32 üstbilgi boyu · JSON üstbilgi · u32 adet · MD5 kayıtları · u32 adet · SHA-256 kayıtları.
Kayıt 8 bayt: özetin ilk 6 baytı + u16 aile sırası; özete göre sıralı (telefonda belleğe alınmadan aranır).
"""
import argparse, csv, glob, json, os, re, struct, sys, time


# Boş dosyanın özeti zararlı listelerine yanlışlıkla girebiliyor.
EMPTY = {"d41d8cd98f00b204e9800998ecf8427e", "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"}


def main():
    args = argparse.ArgumentParser()
    args.add_argument("out")
    args.add_argument("--clamav", required=True)
    args.add_argument("--karma", nargs="*", default=[])
    args.add_argument("--takip", nargs=2, required=True)
    args = args.parse_args()
    families, index = [], {}

    def family(name):
        if name not in index:
            index[name] = len(families)
            families.append(name)
        return index[name]

    md5, sha256 = {}, {}

    def add(digest, name):
        digest = digest.strip().lower()
        table = {32: md5, 64: sha256}.get(len(digest))
        if table is None or not re.fullmatch("[0-9a-f]+", digest):
            return
        if digest in EMPTY:
            return
        table.setdefault(bytes.fromhex(digest)[:6], family(name))

    # Aynı dosya birden çok kaynakta varsa adı en açıklayıcı olan kalsın: önce takip yazılımları, sonra ClamAV.
    certs, packages = {}, {}
    name = None
    section = None
    for line in open(args.takip[0], encoding="utf-8"):
        if line.startswith("- name:"):
            name, section = line.split(":", 1)[1].strip(), None
        elif re.match(r"  \w+:", line):
            section = line.strip().rstrip(":")
        elif line.startswith("  - ") and section == "packages":
            packages[line[4:].strip()] = name
        elif line.startswith("  - ") and section == "certificates":
            certs[line[4:].strip().lower()] = name
    for row in csv.DictReader(open(args.takip[1], encoding="utf-8")):
        add(row["SHA256"], "Stalkerware." + (row["App"] or "Spy"))

    for path in sorted(glob.glob(os.path.join(args.clamav, "**", "*.h[sd]b"), recursive=True)):
        for line in open(path, encoding="latin-1"):
            part = line.rstrip("\n").split(":")
            if len(part) < 3:
                continue
            short = part[2].split("-")[0].split(".")
            if short[0] == "PUA" or "Test" in part[2] or "Eicar" in part[2]:
                continue
            # Telefon zararlılarında tam ad, diğerlerinde tür yeter (liste küçük kalsın).
            add(part[0], ".".join(short[:3] if short[0] == "Andr" else short[:2]))
    add("44d88612fea8a8f36de82e1278abb02f", "Test.Eicar")
    for path in args.karma:
        for line in open(path):
            add(line, "Reported")

    header = json.dumps({"date": int(time.time()), "families": families, "certs": certs, "packages": packages}, ensure_ascii=False).encode()
    with open(args.out, "wb") as out:
        out.write(b"GTZ1" + struct.pack(">I", len(header)) + header)
        for table in (md5, sha256):
            out.write(struct.pack(">I", len(table)))
            out.write(b"".join(key + struct.pack(">H", table[key]) for key in sorted(table)))
    print(f"md5={len(md5)} sha256={len(sha256)} aile={len(families)} imza={len(certs)} paket={len(packages)} boyut={os.path.getsize(args.out)}")
    # Kaynaklardan biri boş geldiyse (ör. indirme hatası) eksik liste yayınlanmasın.
    if len(md5) < 300_000 or len(sha256) < 50_000 or not certs:
        sys.exit("liste eksik")


main()
