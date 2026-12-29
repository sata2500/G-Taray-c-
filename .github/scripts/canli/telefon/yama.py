import sys, zipfile, struct, hashlib
old, new, out = sys.argv[1:4]
O, N = open(old,'rb').read(), open(new,'rb').read()
def rng(d, z):
    for i in zipfile.ZipFile(z).infolist():
        n, e = struct.unpack('<HH', d[i.header_offset+26:i.header_offset+30]); s = i.header_offset+30+n+e
        yield i, s, i.compress_size
idx = {(i.CRC, i.file_size, z, i.compress_type): s for i, s, z in rng(O, old) if z > 64}
ops, pos = [], 0
for i, s, z in sorted(rng(N, new), key=lambda x: x[1]):
    o = idx.get((i.CRC, i.file_size, z, i.compress_type))
    if o is None or O[o:o+z] != N[s:s+z]: continue
    if s > pos: ops.append(('L', pos, s-pos))
    if ops and ops[-1][0]=='C' and ops[-1][1]+ops[-1][2]==o: ops[-1] = ('C', ops[-1][1], ops[-1][2]+z)
    else: ops.append(('C', o, z))
    pos = s+z
if pos < len(N): ops.append(('L', pos, len(N)-pos))
with open(out,'wb') as f:
    for k,a,l in ops:
        f.write(b'C'+struct.pack('>qq',a,l) if k=='C' else b'L'+struct.pack('>q',l)+N[a:a+l])
import os; print(len(ops), os.path.getsize(out)//1024, 'KB', hashlib.md5(N).hexdigest())
