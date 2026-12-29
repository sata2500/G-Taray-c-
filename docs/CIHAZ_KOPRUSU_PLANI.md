# Cihaz köprüsü: araştırma ve plan

Amaç: Claude kendi bilgisayarında (bulut oturumu) bir program çalıştırsın; telefondaki G-Tarayıcı köprü olsun ve telefon
sahibinin izniyle bu programı telefonun hata ayıklama sistemine (ADB) bağlasın. Kablo ve ayrı bilgisayar yok.

Durum: araştırma bitti, geliştirme başlamadı. Aşağıdakilerin hiçbiri henüz gerçek telefonda denenmedi.
Sitelerin WebUSB ile bağlanması (AI Studio) kapsam dışıdır.

## Akış

1. Claude programı başlatır; program sohbete tek kullanımlık bir bağlantı ve kısa bir kod yazar.
2. Bağlantıya dokunulunca G-Tarayıcı sorar: "Claude telefonunuzun hata ayıklama sistemini kullanmak istiyor", kodu gösterir.
3. İzin verilince köprü açılır. Claude deneme sürümünü (`com.gtarayici.browser.debug`) asıl tarayıcının yanına kurar,
   sınar, günlük ve ekran görüntüsü alır.
4. Kalıcı bildirimdeki "Durdur" ya da süre sonu her şeyi kapatır.

## Benzer projeler (Aralık 2026)

Bulut asistanını telefona bağlama fikri ilk değil. Bilgiler projelerin kendi sayfalarından; hiçbiri denenmedi.

| Proje | Ne yapıyor | Bizimkinden farkı |
| --- | --- | --- |
| [Phone Relay](https://github.com/werkeln/Phone-Relay) | Claude Code bulut oturumunu Cloudflare üzerinden telefona bağlar | Ayrı uygulama; telefonun tamamına erişir, uygulama kısıtı isteğe bağlı; sunucu içeriği görür; kurulumu bilgisayar ister; lisansı yok (kodu alınmaz) |
| [Setu](https://github.com/SumukhaK/Setu) | Uçtan uca şifreli uzaktan ADB ve aktarma sunucusu (Apache-2.0) | Bilgisayardaki geliştirici için; ayrı uygulama |
| [AI Termux WADB Toolkit](https://dev.to/jaskran0417/ai-termux-wadb-toolkit-let-cloud-ai-work-with-your-android-phone-no-pc-needed-4g90) | Bulut asistanına Termux içinde komut çalıştırtır (Apache-2.0) | Termux ve betiklerle kurulur |

Bunu yapan bir **tarayıcı** bulunamadı. Phone Relay'in aynı ortamda (bulut oturumu, düz HTTPS, Cloudflare) çalıştığını
belirtmesi yaklaşımın uygulanabilir olduğunu gösterir.

Phone Relay'in kodu okundu (sürüm 08abcaa, çalıştırılmadı): kendi sunucusundan başka adrese bağlanmıyor, telefonda
yalnızca belirli komutları çalıştırıyor. 127.0.0.1 üzerinden kendine bağlanma için libadb-android kullanıyor.

## Şimdilik kullanılacak yol

Claude'un resmi özelliği: Claude masaüstü uygulamasında "Let cloud sessions use this computer". Telefon USB ile
bilgisayara takılır, bulut oturumu izinle o bilgisayarda `adb` çalıştırır
(<https://code.claude.com/docs/en/claude-code-on-the-web>). Bu plan, bilgisayarsız bağlantı için sonraya kalır.

## Yapı

    Claude'un programı  →  buluşma noktası (kullanıcının Cloudflare hesabı)  ←  G-Tarayıcı  →  telefonun adbd'si

- **Köprü tarayıcının içindedir.** Sınanan uygulama ayrı paket olduğu için kurulurken köprü kapanmaz; yalnızca asıl
  tarayıcı güncellenince bağlantı kopar ve yeniden kurulur.
- **Buluşma noktası zorunludur:** bulut oturumu da telefon da yalnızca dışarıya bağlanabilir. Bulut oturumunun vekil
  sunucusu WebSocket desteklemez; program tarafı düz HTTPS (akan yanıt + POST), telefon tarafı WebSocket kullanır.
  Cloudflare Durable Object iki ucu birleştirir.
- **Uçtan uca şifreleme:** anahtar bağlantının `#` sonrasındaki bölümündedir, sunucuya gitmez. Sunucu yalnızca
  şifreli veri taşır ve saklamaz.
- **ADB vekili:** program bilgisayarda `localhost` üzerinde bir ADB cihazı gibi görünür, böylece gerçek `adb` ve
  `.github/scripts/canli` adımları kullanılabilir. Tarayıcı akışları kendi eşleştirilmiş anahtarıyla adbd'ye açar; bu
  yüzden her isteği görür, kurala göre geçirir ya da reddeder ve listeler.
- **ADB istemcisi:** libadb-android (GPL-3.0 / Apache-2.0) ya da aynı protokolün küçük bir uygulaması. Kütüphane
  güvenlik denetiminden geçmemiş; seçmeden önce kodu incelenecek.

## Güvenlik kuralları

1. Özellik kapalı gelir; Ayarlar'da açılır. Her oturum telefonda ayrıca onaylanır, kod iki tarafta aynı olmalıdır.
2. Web sayfaları köprüye erişemez; tek giriş, onay penceresini açan bağlantıdır.
3. Varsayılan kapsam deneme sürümüdür: öndeki uygulama o değilse görüntü alınmaz, dokunulmaz. Tüm telefon ayrı izindir.
4. Yapılan her iş telefonda listelenir.
5. Android 14, 15 ve 16'da güvenlik yaması 2026-05-01'den eskiyse köprü açılmaz (CVE-2026-0073: aynı ağdaki biri
   kablosuz hata ayıklamaya izinsiz girebiliyor).
6. Oturum bitince kablosuz hata ayıklama kapatılır; ortak Wi-Fi'de uyarı verilir.
7. Ekran görüntüleri Claude'a, yani Anthropic'e gider.
8. Ekranda görünen yazılar komut sayılmaz: bir sayfa Claude'a yön vermeye çalışabilir. 3. kural bunun içindir.

## Riskler

- **Google telefonun kendine bağlanmasını kısıtlayabilir.** Temmuz 2026'da bir ADB geliştiricisi adbd'nin yalnızca
  Wi-Fi arayüzünü dinlemesini önerdi. Karar yok. Köprü 127.0.0.1 yanında telefonun Wi-Fi adresini de dener; bunun
  kısıtlamadan sonra da çalışacağı kesin değil.
- Android 17'de kablosuz hata ayıklama yenilendi (ADB Wi-Fi 2.0); kendine bağlanma için belgede bilgi yok.
- Bağlantı noktası her açılışta değişir; mDNS ile bulunur. Wi-Fi bağlantısı gerekir.
- Bazı üreticiler dokunma ve kurma için ek geliştirici ayarı ister.
- Android arka plandaki tarayıcıyı kapatabilir; köprü kalıcı bildirimli bir hizmette çalışır.

## Adımlar

1. **Buluşma noktası ve program:** sunucu, şifreli kanal, sahte telefonla sınama.
2. **Tarayıcıda köprü:** eşleştirme, onay penceresi, bildirim, "Durdur"; ilk iş ekran görüntüsü ve günlük.
3. **Tam denetim:** kurma, dokunma, yazma; canlı test adımlarının telefonda çalışması.
4. **Arka planda sınama:** deneme sürümünü sanal ekranda açmak, telefon kullanılırken test (denenecek).

## Kaynaklar

- libadb-android: <https://github.com/MuntashirAkon/libadb-android>
- ADB kısıtlama tartışması: <https://kitsumed.github.io/blog/posts/android-may-soon-restrict-on-device-adb/>
- CVE-2026-0073: <https://source.android.com/docs/security/bulletin/2026/2026-05-01>
- ADB Wi-Fi 2.0: <https://android-developers.googleblog.com/2026/09/wireless-debugging-adb-wifi-2.html>
- Sanal ekran: <https://sources.debian.org/src/scrcpy/3.3.4-1/doc/virtual_display.md>
