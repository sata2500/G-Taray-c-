# Cihaz köprüsü: araştırma ve plan

Amaç: Claude kendi bilgisayarında (bulut oturumu) bir program çalıştırsın; telefondaki G-Tarayıcı köprü olsun ve telefon
sahibinin izniyle bu programı telefonun hata ayıklama sistemine (ADB) bağlasın. Kablo ve ayrı bilgisayar yok.

Durum: sunucu, araç programı ve tarayıcı tarafı yazıldı; gerçek `adb` ve sahte telefonla sınandı. **Gerçek telefonda henüz
denenmedi.** Kurulum ve kullanım: `tools/device-bridge/README.md`.
Sitelerin WebUSB ile bağlanması (AI Studio) kapsam dışıdır.

## Akış

1. Kullanıcı Ayarlar → Cihaz köprüsü'nde kapsamı ve süreyi seçip tek kullanımlık, şifreli bir bağlantı oluşturur ve paylaşır.
2. Araç bağlantıyla katılır; telefonda izin penceresi ve iki tarafta aynı olması gereken kod çıkar.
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
- **ADB istemcisi:** tarayıcının kendi küçük istemcisi (`bridge/AdbClient.kt`); dış kütüphane yok.
- **Ayrı ekran:** `bridge/VirtualScreen.kt`, hata ayıklama kabuğunun yetkisiyle ayrı işlemde sanal ekran açar (deneysel).

## Güvenlik kuralları

1. Kendiliğinden hiçbir şey çalışmaz; her oturum elle başlatılır ve telefonda onaylanır, kod iki tarafta aynı olmalıdır.
2. Web sayfaları köprüye erişemez; bağlantıyı yalnızca kullanıcı üretir.
3. Varsayılan kapsam deneme sürümüdür: öndeki uygulama o değilse görüntü alınmaz, dokunulmaz. Tüm telefon ayrı izindir.
4. Yapılan her iş telefonda listelenir.
5. Android 14, 15 ve 16'da güvenlik yaması 2026-05-01'den eskiyse köprü açılmaz (CVE-2026-0073: aynı ağdaki biri
   kablosuz hata ayıklamaya izinsiz girebiliyor).
6. Kablosuz hata ayıklamayı köprü açtıysa oturum bitince kapatır.
7. Ekran görüntüleri Claude'a, yani Anthropic'e gider.
8. Ekranda görünen yazılar komut sayılmaz: bir sayfa Claude'a yön vermeye çalışabilir. 3. kural bunun içindir.

## Riskler

- **Google telefonun kendine bağlanmasını kısıtlayabilir.** Temmuz 2026'da bir ADB geliştiricisi adbd'nin yalnızca
  Wi-Fi arayüzünü dinlemesini önerdi. Karar yok. Köprü şu an yalnızca 127.0.0.1'i
  dener; kısıtlama gelirse değişmesi gerekir.
- Android 17'de kablosuz hata ayıklama yenilendi (ADB Wi-Fi 2.0); kendine bağlanma için belgede bilgi yok.
- Android 17'de uygulamalar arası 127.0.0.1 trafiği için `USE_LOOPBACK_INTERFACE` izninden söz ediliyor. Resmî davranış
  sayfalarında doğrulanamadı; önlem olarak bildirimde duruyor (tanınmayan izin zararsızdır), etkisi telefonda görülecek.
- Bağlantı noktası her açılışta değişir; telefonun açık bağlantı noktaları denenerek bulunur. Wi-Fi bağlantısı gerekir
  (isteğe bağlı olarak yalnızca telefon her yeniden başladığında bir kez; kullanıcının Wi-Fi'si yok, bu yol onun için).
- Bazı üreticiler dokunma ve kurma için ek geliştirici ayarı ister.
- Android arka plandaki tarayıcıyı kapatabilir; köprü kalıcı bildirimli bir hizmette çalışır.

## Ekran kapalıyken çalışma (0.53.0)

Ayrı ekran kilitten etkilenmez, ama kilitte bağlantı kopuyordu: "USB varsayılanı" dosya aktarımıysa Android kilitte USB
işlevini değiştirir, bu da hata ayıklama hizmetini (adbd) yeniden başlatır; ayrı ekran ve içindeki uygulama onunla gider
(vivo V2244, Android 15'te günlükte görüldü). Köprü oturum boyunca bu ayarı kapatır (`svc usb setScreenUnlockedFunctions`),
bitince geri koyar. Yine de koparsa ekran telefonun gerçek ölçüsünde yeniden kurulur ve izleme penceresi temizlenir.

0.53.1: Kilitte ayrı ekranın güç grubu da uyuyordu; görüntü ve ağaç sürüyor, ama Android dokunma ve yazıyı hata vermeden atıyordu.
`VirtualScreen.keepAwake` yalnızca o grubu uyandırır ve kilit ekranının 7 saniyelik zaman aşımına karşı ara ara kullanımda sayar.
Ayrı ekran `STEAL_TOP_FOCUS_DISABLED` ile açılır: yoksa her dokunuşta odak oraya geçiyor, kullanıcının geri tuşu ve klavyesi denenen uygulamaya gidiyordu.

## Bildirim, soru, pil sınırı (0.54.0)

- `gt:notify:` ve `gt:ask:` telefona bildirim gönderir (`BridgeMessages`); başlıklar sabittir, metin yalnızca gövdede görünür ve temizlenir.
- Pil sınırın altına inince (şarjda değilse) oturum kapanır; başlangıçta zaten altındaysa sınır %5 olur.
- Son uygulamalar temizlenince ayrı ekrandaki görev de siliniyordu (`wm_task_removed`). Ayrı ekrana yönlenen `am start`
  artık `--activity-exclude-from-recents` ile açar.
- İzleme penceresi: başarısız çizim yeniden denenir, kapat/aç olayları sırayla işlenir, 10 saniye komut gelmezse "Araç düşünüyor" yazar.

## Sıradaki fikirler

| # | Fikir | Neden |
|---|---|---|
| 1 | Koptuktan sonra denenen uygulamayı kendiliğinden yeniden açmak | Uzun görev insansız sürer |
| 3 | Bildirimde şu an yapılan iş ve geçen süre | Pencere açmadan izleme |
| 4 | Oturum sonunda rapor: adımlar, ekran görüntüleri, çökmeler | Ne denendiği görünür |
| 5 | Veri sınırı (ör. oturumda en çok 200 MB) | Mobil veride güvenli |
| 6 | Ayrı ekranın videosunu kaydetmek | Animasyon ve takılma sorunları |
| 7 | Dokunma kaydedip yineleme | Her sürümde aynı deneme, daha az bekleme |
| 8 | Ayrı ekranda yazı boyutu, tema, dil ve ekran ölçüsü denemek | Telefonun kendi ayarı değişmeden |

## Kaynaklar

- Android 17 davranış değişiklikleri: <https://developer.android.com/about/versions/17/behavior-changes-all>
- ADB kısıtlama tartışması: <https://kitsumed.github.io/blog/posts/android-may-soon-restrict-on-device-adb/>
- CVE-2026-0073: <https://source.android.com/docs/security/bulletin/2026/2026-05-01>
- ADB Wi-Fi 2.0: <https://android-developers.googleblog.com/2026/09/wireless-debugging-adb-wifi-2.html>
- Sanal ekran: <https://sources.debian.org/src/scrcpy/3.3.4-1/doc/virtual_display.md>
