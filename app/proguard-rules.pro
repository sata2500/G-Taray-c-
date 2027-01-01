# GeckoView ve Mozilla bileşenleri kendi consumer kurallarını getirir.
# Uygulamaya özel kurallar buraya eklenir.

# apksig, ASN.1 kodlaması için yansıma kullanır.
-keep class com.android.apksig.** { *; }
-dontwarn com.android.apksig.**

# NewPipe Extractor ve JavaScript motoru (Rhino) yansıma kullanır.
-keep class org.schabi.newpipe.extractor.** { *; }
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.classfile.** { *; }
-keepclassmembers class * extends com.google.protobuf.GeneratedMessageLite { <fields>; }
-dontwarn org.mozilla.javascript.**
-dontwarn java.beans.**
-dontwarn javax.script.**
-dontwarn jdk.dynalink.**
-dontwarn org.jspecify.annotations.**

# Oynatıcı, yanıtın ham akışını okur (bkz. player/RangeReader.rawStream).
-keepclassmembers class mozilla.components.concept.fetch.Response$Body { java.io.InputStream *; }

# Sayfa yüzeyinin değiştiğini Gecko'ya kilitlenmeden bildirmek için (bkz. engine/SurfaceRelay).
-keepclassmembers class org.mozilla.geckoview.GeckoView { *** mSurfaceWrapper; *** mDisplay; }
# Sekme önizlemesini küçük boyda çekmek için (bkz. thumbnails/SmallCaptureView).
-keepclassmembers class org.mozilla.geckoview.GeckoView$Display { *** mDisplay; }

# LiteRT'nin yerel kodu Java sınıflarına adıyla ulaşır (oynatıcıda konuşma ayırma).
-keep class org.tensorflow.lite.** { *; }
-dontwarn org.tensorflow.lite.**

# Tor'un yerel kodu Java sınıfına ve alanlarına adıyla ulaşır.
-keep class org.torproject.jni.TorService { *; }
-keep class net.freehaven.tor.control.** { *; }
-keep class go.** { *; }
-keep class IPtProxy.** { *; }

# Cihaz köprüsünün ayrı ekranı uygulamanın dışından, hata ayıklama kabuğundan adıyla başlatılır (bkz. bridge/VirtualScreen).
-keep class com.gtarayici.browser.bridge.VirtualScreen { public static void main(java.lang.String[]); }
-keepclassmembers class com.gtarayici.browser.bridge.VirtualScreen$ShellContext { *; }

# ML Kit parçalarını manifestteki adlarından boş kurucuyla oluşturur; R8 (tam kip) kurucuları kullanılmıyor sanıp siliyordu.
-keep class * implements com.google.firebase.components.ComponentRegistrar { <init>(); }
