// Denetimler için sıkıştırmasız zip: başına `prefix` konur, adresler ona göredir.
import zlib from "node:zlib";

export function fakeZip(files, prefix = "") {
  const parts = [Buffer.from(prefix)], directory = [];
  let at = parts[0].length;
  const put = (b) => { parts.push(b); at += b.length; };
  for (const [name, data] of Object.entries(files)) {
    const h = Buffer.alloc(30), d = Buffer.alloc(46), n = Buffer.from(name), crc = zlib.crc32(data);
    h.writeUInt32LE(0x04034b50); h.writeUInt32LE(crc, 14); h.writeUInt32LE(data.length, 18); h.writeUInt32LE(data.length, 22); h.writeUInt16LE(n.length, 26);
    d.writeUInt32LE(0x02014b50); d.writeUInt32LE(crc, 16); d.writeUInt32LE(data.length, 20); d.writeUInt32LE(data.length, 24); d.writeUInt16LE(n.length, 28); d.writeUInt32LE(at, 42);
    directory.push(d, n);
    put(h); put(n); put(data);
  }
  const dir = Buffer.concat(directory), end = Buffer.alloc(22);
  end.writeUInt32LE(0x06054b50); end.writeUInt16LE(Object.keys(files).length, 8); end.writeUInt16LE(Object.keys(files).length, 10); end.writeUInt32LE(dir.length, 12); end.writeUInt32LE(at, 16);
  return Buffer.concat([...parts, dir, end]);
}
