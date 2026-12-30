# Gerçek telefonda canlı test

`telefon.py`, `../test.py` adımlarını cihaz köprüsüyle bağlı bir telefonda çalıştırır. `src/Goz.java` telefonda çalışan
küçük bir UiAutomation programıdır: ekran ağacını hızlı verir ve dokunur (`goz.py` onu kullanır). `kos.sh` bir bölümü,
`sira.sh` sıradaki bölümleri art arda çalıştırır; `paket.sh` küçültülmüş debug paketini hazırlar.

Betiklerdeki klasör yolları geliştirme ortamına özeldir; başka yerde kullanırken `kos.sh`, `paket.sh` ve `durum.sh`
içinden değiştirin. Telefonun genel ayarlarını bozan ve kişisel dosyalara dokunan adımlar `telefon.py` içinde engellidir.

`ozet.sh` kuyruğun sonucunu, `olc.sh` ve `fs.py` sürüm yapısında (benchmarkRelease) kare sürelerini gösterir. `src/WebApp.java`
yüklü web uygulaması ekranını yönetici yetkisi olmadan açar.

## Durum (0.51.0)

Adımlar vivo V2244'te (Android 15, mobil veri) çalıştırıldı.

Telefonda denenemeyenler: parmak izi isteyenler (yedek, uygulama parolası, kasa, parola silmeyi geri alma), ekranı
kapatan ya da telefonun genel ayarını bozan adımlar (`background_audio`, `activity_death`), ağ dinleme gerektiren Tor
sızıntı adımları (`tor_check`, `tor_webrtc`) ve köprünün "Ayrı ekranda çalıştır" seçeneği. Çalıştırılmayanlar: `tor_cold`, `tor_bridge`, `freeze_*`, `shorts_compare`.
Bunların dışında kalanlar geçti.

Bilinen farklar: `app_link` yüklü ve etkin bir YouTube uygulaması ister; `download` telefonda aynı adlı dosya varsa
"(1)" ekini beklemez.

Ölçüm: soğuk açılış 485-598 ms; sekmelerde kaydırırken kare başına ekran kartı süresi 13,2 → 9,7 ms.
