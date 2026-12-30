import android.content.*; import android.net.Uri; import java.lang.reflect.*;
/** Dışa kapalı WebAppActivity'yi uygulamanın kendi yetkisiyle açar (run-as ile). */
public class WebApp { public static void main(String[] a) throws Exception {
 Intent i=new Intent("mozilla.components.feature.pwa.VIEW_PWA", Uri.parse(a[1])).setClassName(a[0],"com.gtarayici.browser.webapp.WebAppActivity").addFlags(0x10000000);
 Object s=Class.forName("android.app.ActivityManager").getMethod("getService").invoke(null);
 for(Method m:s.getClass().getMethods()) if(m.getName().equals("startActivityAsUserWithFeature")){ Class<?>[] t=m.getParameterTypes(); Object[] v=new Object[t.length]; for(int k=0;k<t.length;k++) v[k]=t[k]==int.class?(Object)0:null; v[1]=a[0]; for(int k=0;k<t.length;k++) if(t[k]==Intent.class) v[k]=i; System.out.println(m.invoke(s,v)); }
 System.exit(0); }}
