import android.app.UiAutomation;
import android.graphics.Rect;
import android.os.*;
import android.view.*;
import android.view.accessibility.*;
import java.io.*;
import java.util.*;

/** Test gözü: stdin'den komut okur, stdout'a tek satır yanıt yazar. Kabuk yetkisiyle çalışır. */
public class Goz {
    static UiAutomation ui;
    static PrintStream out;
    public static void main(String[] a) throws Exception {
        Looper.prepareMainLooper();
        out = new PrintStream(new FileOutputStream(FileDescriptor.out), false, "UTF-8");
        HandlerThread t = new HandlerThread("goz"); t.start();
        Class<?> conn = Class.forName("android.app.UiAutomationConnection");
        Class<?> iconn = Class.forName("android.app.IUiAutomationConnection");
        ui = (UiAutomation) UiAutomation.class.getDeclaredConstructor(Looper.class, iconn).newInstance(t.getLooper(), conn.getDeclaredConstructor().newInstance());
        UiAutomation.class.getMethod("connect").invoke(ui);
        android.accessibilityservice.AccessibilityServiceInfo i = ui.getServiceInfo();
        i.flags |= 0x40 | 0x10 | 0x02; // pencereler, kimlikler, önemsiz görünümler
        ui.setServiceInfo(i);
        out.println("hazir"); out.flush();
        BufferedReader in = new BufferedReader(new InputStreamReader(System.in, "UTF-8"));
        for (String line; (line = in.readLine()) != null; ) {
            String r;
            try { r = run(line.trim().split(" ")); } catch (Throwable e) { r = "HATA " + e; }
            out.println(r.replace('\n', ' ')); out.flush();
        }
        System.exit(0);
    }
    static String run(String[] w) throws Exception {
        switch (w[0]) {
            case "bak": return dump(Integer.parseInt(w[1]), Integer.parseInt(w[2]));
            case "dokun": return touch(new float[][]{{f(w[1]), f(w[2]), f(w[1]), f(w[2])}}, w.length > 3 ? Integer.parseInt(w[3]) : 40, false);
            case "kaydir": return touch(new float[][]{{f(w[1]), f(w[2]), f(w[3]), f(w[4])}}, Integer.parseInt(w[5]), false);
            case "iki": return touch(new float[][]{{f(w[1]), f(w[2]), f(w[3]), f(w[4])}, {f(w[5]), f(w[6]), f(w[7]), f(w[8])}}, Integer.parseInt(w[9]), false);
            case "tus": { int k = Integer.parseInt(w[1]); long n = SystemClock.uptimeMillis();
                boolean ok = ui.injectInputEvent(new KeyEvent(n, n, 0, k, 0, 0, -1, 0, 0, 0x101), true) & ui.injectInputEvent(new KeyEvent(n, n + 20, 1, k, 0, 0, -1, 0, 0, 0x101), true);
                return "" + ok; }
            case "bekle": { long n = SystemClock.uptimeMillis(); try { ui.waitForIdle(Long.parseLong(w[1]), Long.parseLong(w[2])); } catch (java.util.concurrent.TimeoutException e) { return "mesgul " + (SystemClock.uptimeMillis() - n); } return "bos " + (SystemClock.uptimeMillis() - n); }
        }
        return "HATA komut";
    }
    static float f(String s) { return Float.parseFloat(s); }
    static String touch(float[][] p, int ms, boolean x) throws Exception {
        int n = p.length; long down = SystemClock.uptimeMillis();
        MotionEvent.PointerProperties[] pp = new MotionEvent.PointerProperties[n]; MotionEvent.PointerCoords[] pc = new MotionEvent.PointerCoords[n];
        for (int i = 0; i < n; i++) { pp[i] = new MotionEvent.PointerProperties(); pp[i].id = i; pp[i].toolType = 1; pc[i] = new MotionEvent.PointerCoords(); pc[i].pressure = 1; pc[i].size = 1; pc[i].x = p[i][0]; pc[i].y = p[i][1]; }
        send(down, down, 0, 1, pp, pc);
        if (n == 2) send(down, down, 5 | (1 << 8), 2, pp, pc);
        while (true) {
            long now = SystemClock.uptimeMillis(); float q = Math.min(1f, (now - down) / (float) ms);
            for (int i = 0; i < n; i++) { pc[i].x = p[i][0] + (p[i][2] - p[i][0]) * q; pc[i].y = p[i][1] + (p[i][3] - p[i][1]) * q; }
            if (q >= 1) break;
            send(down, now, 2, n, pp, pc);
            Thread.sleep(8);
        }
        long now = SystemClock.uptimeMillis();
        if (n == 2) send(down, now, 6 | (1 << 8), 2, pp, pc);
        send(down, now, 1, 1, pp, pc);
        return "tamam";
    }
    static void send(long down, long now, int action, int n, MotionEvent.PointerProperties[] pp, MotionEvent.PointerCoords[] pc) {
        MotionEvent e = MotionEvent.obtain(down, now, action, n, pp, pc, 0, 0, 1, 1, 0, 0, 0x1002, 0);
        ui.injectInputEvent(e, (action & 0xff) != 2); e.recycle();
    }
    static String dump(int idle, int max) {
        String state = "bos";
        if (max > 0) try { ui.waitForIdle(idle, max); } catch (Exception e) { state = "mesgul"; }
        try { AccessibilityNodeInfo.class.getMethod("refresh"); ui.getClass().getMethod("clearCache").invoke(ui); } catch (Throwable e) { }
        StringBuilder b = new StringBuilder("{\"durum\":\"" + state + "\",\"pencereler\":[");
        boolean first = true;
        for (AccessibilityWindowInfo w : ui.getWindows()) {
            AccessibilityNodeInfo root = w.getRoot();
            if (root == null) continue;
            if (!first) b.append(','); first = false;
            b.append("{\"tur\":").append(w.getType()).append(",\"paket\":").append(q(root.getPackageName())).append(",\"odak\":").append(w.isFocused()).append(",\"dugum\":[");
            int[] c = {0}; walk(root, b, c, 0, -1); b.append("]}");
        }
        return b.append("]}").toString();
    }
    static void walk(AccessibilityNodeInfo n, StringBuilder b, int[] c, int depth, int parent) {
        if (n == null || depth > 80 || c[0] > 4000) return;
        int me = parent;
        if (n.isVisibleToUser()) {
            Rect r = new Rect(); n.getBoundsInScreen(r);
            if (c[0]++ > 0) b.append(',');
            me = c[0] - 1;
            b.append("[").append(parent).append(",").append(q(n.getText())).append(",").append(q(n.getContentDescription())).append(",").append(q(n.getClassName())).append(",")
             .append(r.left).append(",").append(r.top).append(",").append(r.right).append(",").append(r.bottom).append(",\"")
             .append(n.isClickable() ? "t" : "").append(n.isLongClickable() ? "u" : "").append(n.isFocused() ? "o" : "").append(n.isChecked() ? "i" : "").append(n.isCheckable() ? "k" : "")
             .append(n.isEnabled() ? "" : "p").append(n.isSelected() ? "s" : "").append(n.isScrollable() ? "y" : "").append(n.isHeading() ? "b" : "").append(n.isPassword() ? "g" : "").append("\",")
             .append(q(n.getStateDescription())).append(",").append(q(n.getHintText())).append("]");
        }
        for (int i = 0; i < n.getChildCount(); i++) walk(n.getChild(i), b, c, depth + 1, me);
    }
    static String q(CharSequence s) {
        if (s == null) return "\"\"";
        StringBuilder b = new StringBuilder("\"");
        for (int i = 0; i < s.length() && i < 1500; i++) { char ch = s.charAt(i);
            if (ch == '"' || ch == '\\') b.append('\\').append(ch); else if (ch < 32 || ch == 0x2028 || ch == 0x2029) b.append(String.format("\\u%04x", (int) ch)); else b.append(ch); }
        return b.append('"').toString();
    }
}
