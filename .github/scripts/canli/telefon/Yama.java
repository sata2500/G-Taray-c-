import java.io.*; import java.nio.channels.*;
/** Yama <eski> <yama> <yeni>: 'C' uzak(8) boy(8) eskiden kopya, 'L' boy(8) veri. */
public class Yama { public static void main(String[] a) throws Exception {
  try (RandomAccessFile o = new RandomAccessFile(a[0], "r"); DataInputStream p = new DataInputStream(new BufferedInputStream(new FileInputStream(a[1]), 1<<20)); FileOutputStream n = new FileOutputStream(a[2])) {
    byte[] b = new byte[1<<20]; int k;
    while ((k = p.read()) >= 0) {
      if (k == 'C') { long off = p.readLong(), len = p.readLong(); o.seek(off); while (len > 0) { int r = o.read(b, 0, (int) Math.min(b.length, len)); if (r < 0) throw new EOFException(); n.write(b, 0, r); len -= r; } }
      else { long len = p.readLong(); while (len > 0) { int r = p.read(b, 0, (int) Math.min(b.length, len)); if (r < 0) throw new EOFException(); n.write(b, 0, r); len -= r; } }
    } } } }
