# İyileştirme planı (0.49.0 ve sonrası)

Uygulamanın baştan sona incelenmesinin sonucu: ne bulundu, ne yapıldı, ne bilerek yapılmadı ve sırada ne var.
İnceleme: 273 Kotlin dosyası (51.508 satır), 390 birim testi, iş akışları, yayınlanan APK'nın içi ve güncel Android/Firefox kaynakları.

## 0.49.0'da yapılanlar

| Alan | Bulgu | Yapılan |
|---|---|---|
| Adres çubuğu | Her harfte 2.000 geçmiş kaydı okunup arayüz iş parçacığında süzülüyordu; sıralama yalnızca ziyaret sayısına bakıyordu | Dizin bir kez, arka planda kurulur (`search/HistoryIndex.kt`). Eşleşmenin yeri, tazelik ve sıklık birlikte tartılır; birden çok sözcük aranır; sık gidilen sitenin adı yazarken tamamlanır |
| Geçmiş | Liste ve arama son 500 kayıtla sınırlıydı | Liste kaydırdıkça uzar, arama bütün geçmişte yapılır |
| Yarıda kesilen işler | Yedek geri yükleme, kasaya aktarma, silme ve "Geri al" gibi işler ekrandan çıkınca iptal oluyordu | Uygulama ömrünce süren kapsamda çalışırlar. Geri yüklemenin veritabanı bölümü tek işlemdir: ya hepsi ya hiçbiri |
| İptal | `runCatching`, iptali de hata sayıyordu (güncelleme, eşitleme, VPN bileşeni, indirme) | `catching` yardımcısı iptali yukarı iletir |
| Açılış profili | Son profil 0.14.0'dandı ve neredeyse yalnızca tanıtım ekranını içeriyordu: üretici, adı değişen düğmeyi bulamayınca adımları sessizce atlıyordu | Üretici bulunamayan adımda hata verir; arama, sekmeler, geçmiş, ayarlar, haber akışı ve indirilenler profile girdi. Elle başlatılan iş akışı (`acilis-profili.yml`) |
| Android ile bütünleşme | Seçili metinle arama ve ana ekran arama çubuğu yoktu | İkisi de eklendi |
| Erişilebilirlik | Bölüm başlıkları ekran okuyucuda başlık değildi; parolayı göster düğmesinin adı yoktu | Düzeltildi |
| Boyut | Kütüphanelerin 100'den fazla dildeki metni pakete giriyordu | Yalnızca Türkçe ve İngilizce |
| Yayın güvenliği | İmza anahtarı, bütün derleme eklentilerinin çalıştığı işin içindeydi; dış eylemler değişebilen etikete bağlıydı | Derleme ve imzalama ayrı işler; dış eylemler commit kimliğine bağlı |
| Denetim | Testler yalnızca yayında çalışıyordu | Her gönderimde birim testi ve lint (`denetim.yml`); emülatör yine yalnızca elle |

**Açılış ölçümü** (Android 14 emülatörü, dönüşümlü sıra, 40'ar soğuk açılış, ilk kare): profilsiz 3.591 ms, yeni profille
3.588 ms; fark −3 ms, %95 aralık [−217, +218]. Profil emülatörde açılışı ölçülebilir biçimde değiştirmiyor; yani açılış süresini
belirleyen, derlenmemiş kod değil başka bir iş. Emülatör ekranı yazılımla çizdiği için süreler telefondakinden uzundur ve
telefondaki kazanç ölçülmedi. İlk ölçümde görünen +0,6 sn, sabit sıradan gelen gürültüydü; bu yüzden ölçüm artık dönüşümlü.

## Bakıldı, yapılmadı

| Konu | Neden |
|---|---|
| Yalıtılmış içerik süreci | Firefox'un Android sürümünde de kapalı ([bug 1565196](https://bugzilla.mozilla.org/show_bug.cgi?id=1565196)); erken açmak siteleri bozabilir |
| Site yalıtımı (Fission) | Kullandığımız motorda zaten açık |
| `collectAsStateWithLifecycle`e toplu geçiş | 184 yer; görünür kazancı az, kilit ekranlarında eski durumun bir an görünme riski var |
| Bağımlılık güncellemesi | Hepsi en son kararlı sürümde; media3 1.12 ve Mozilla bileşenleri 163 henüz deneme sürümü |

## Sıradaki öneriler (öncelik sırasıyla)

1 (açılış), 3 (konuşma modeli) ve 7 (eski geçmiş) 0.65.0'da yapıldı; 2'den veritabanı geçişleri, kütüphane ve profil testleri de.

| # | Öneri | Kazanç | İş | Not |
|---|---|---|---|---|
| 2 | Testsiz paketlere test: data, library, profiles, qr, reader, thumbnails, translate, weather, webapp | Güncellemede bozulmayı önler | Orta | Önce veritabanı geçişleri |
| 4 | Tablet ve yatay ekran düzeni | Geniş ekranda iki sütun | Çok | Tablet kullanılacaksa |
| 5 | Klavye kısayolları (Ctrl+T, Ctrl+L, Ctrl+F…) | Bluetooth klavye ve masaüstü kipi | Az | |
| 6 | Bağımlılıklar için güvenlik uyarısı ve özet doğrulaması | Kötü niyetli güncellemeye karşı koruma | Az | Depo ayarı gerekir |
| 8 | Büyük dosyaları bölmek (`DownloadQueue` 1.070 satır vb.) | Bakım kolaylığı | Orta | Kullanıcı bir fark görmez |
| 9 | İngilizce arayüz | Başkalarıyla paylaşma | Çok | Yalnızca istenirse |
| 10 | LiteRT 2.x'e geçiş | Güncel kalmak | Orta | Konuşma ayırma yeniden sınanmalı |

## Yeni özellik fikirleri (0.53.0 incelemesi)

1 (boş sekmeler) ve 2 (kullanılmayan sekmeler) 0.54.0'da, 3 (kısa video sınırı) 0.65.0'da,
4 (görselden yazı) ve 6 (çevrimdışı saklama) 0.55.0–0.56.0'da, 5 (sayfayı izle) ve 7 (vurgu, not) 0.66.0'da yapıldı.

| # | Fikir | Kazanç | İş |
|---|---|---|---|
| 8 | Uzun sayfanın cihazda özeti | Hızlı okuma | Çok; küçük modelin Türkçesi önce ölçülmeli |

## 0.65.0 açılış ölçümü

Gerçek telefon (Android 15), soğuk açılış, `am start -W` TotalTime, 16'şar açılış, peş peşe iki sürüm: 0.64.0 ortası ~710 ms
(632–1.062), 0.65.0 ~600 ms (568–681). Ana iş parçacığını bekletenler (Perfetto): etkin profilin eşzamanlı okunması 10–13 ms,
VPN hazırlığı 11–14 ms, iki ağ dinleyicisinin aynı anda kaydı 16–26 ms, yazı motorunun ilk kurulumu (ICU) 20–28 ms,
WorkManager'ın kendiliğinden başlaması 4 ms. Hepsi arka plana alındı ya da ihtiyaç anına bırakıldı.

**Akıcılık** (aynı telefon, 60 Hz, `dumpsys gfxinfo`, dört aç-kapa): ana sayfada menü 61 → 23 takılan kare (%15 → %8),
sekmeler 57 → 15 (%25 → %9), ikişer ölçümün ortalaması;
haber akışını kaydırma %1. Aynı koşulda Chrome'un menüsü %14. Neden: düğmedeki dalga efekti ile açılma hareketi, arkadaki ana sayfayı
(haber görselleri dahil) her karede baştan çizdiriyordu. Hareket sürerken iki sayfa da bir kez çizilip doku olarak taşınır
(`CompositingStrategy.Offscreen`); menü ve sekme düğmelerinde dalga efekti yoktur.

**Arka plan**: site açıkken uygulama arkaya alındıktan 20 sn sonra 60 sn boyunca altı sürecin toplam işlemci kullanımı 0,00 sn.

## 0.66.0 kararları

- **Site bildirimleri** yalnızca uygulama çalışırken gelir. Kapalıyken gelmesi için GeckoView'in `WebPushController`'ına bir itme
  sunucusu (Firebase gibi) bağlamak gerekir; bu, Google hizmeti ve bir anahtar sunucusu ister, bilinçli olarak eklenmedi.
- **Sayfayı izle** `:izle` sürecinde `JobService` ile çalışır, motoru başlatmaz. Sayfanın sunucudan gelen HTML'ini okur: giriş ya da betik
  isteyen sayfalar izlenemez. VPN açıkken vekil üzerinden çıkar; yol bilinmiyorsa denetlemez.
- **Adres doldurma**: motor bölgeyi bilmezse ABD sayar ve Türkiye'nin illerini atar; `browser.search.region` telefonun dilinden verilir.
  İl, Türkçe yazımıyla ("İstanbul") tanınır; "Istanbul" yazılırsa motor ili kayda almaz.
- **Kart**: güvenlik kodu hiç saklanmaz; doldurmadan önce kilit sorulur. Web uygulaması pencerelerinde de doldurulur (0.67.0).

## 0.67.0 güvenlik denetimi

Yöntem: telefonda çalışan yerel sunucudan düşmanca sayfalar açıldı (yerel dosya ve iç adreslere erişim, açılır pencere ve indirme seli,
5–10 milyon karakterlik başlık, uyarı, adres, bildirim, paylaşma, medya bilgisi; bellek doldurma ve sonsuz döngü; sahte niyetler).

- **Metin sınırları** (`engine/PageLimits`): sayfadan gelen her metin geçmişe, bildirime, panoya ya da başka uygulamaya verilmeden kısaltılır.
  Android'de tek parça veri ~1 MB'ı, veritabanı satırı ~2 MB'ı aşınca uygulama kapanır. Veritabanı 6→7 geçişi eski bozuk satırları onarır.
- **Zararlı site listesi** (`reflex/DangerList`): karmaları dosyada sıralı durur ve bellek eşlemeyle aranır; adres telefondan çıkmaz.
- **İtme** (`push/`): Firebase projesi yoktur; abonelik doğrudan Google Play Hizmetleri'nden alınır, ileti telefonda çözülür (RFC 8291).
  0.66.0'daki "eklenmedi" kararı kullanıcının isteğiyle değişti. İtme bağlantısı VPN ve Tor'dan geçmez.
- **YouTube masaüstü**: seçim `PREF` çerezindedir; yalnızca `m.youtube.com/?app=m&persist_app=1` geri çevirir, `www` çevirmez.
- VPN ve Tor açıkken sızıntı bu denetimde yeniden ölçülmedi.

## 0.68.0 dosya taraması ve telefon genelinde doldurma

- **İmza listesi**: `zararli-listesi.yml` haftada iki kez derler, `zararli-listesi` ön sürümüne koyar (güncelleme denetimi görmez). Liste belleğe
  alınmaz; dosyada ikili aramayla bulunur. ClamAV'ın gövde kalıpları (`.ndb`, `.ldb`) alınmadı: yalnızca özetler. MalwareBazaar'ın doğrudan
  dışa aktarımı 21 Ekim 2026'dan beri anahtar istiyor, `malicious-hash` derlemesinden geliyor.
- **Tarama** (`reflex/scan`): her okuma sınırlıdır (zip bombası). Kendiliğinden karantina yalnızca imza eşleşmesinde ya da çok yüksek puanla
  birlikte gizlenme izi varsa olur; güçlü izinli dürüst uygulamalar yerinde kalır, kurulurken uyarılır.
- **Ağ**: motorun ağ bileşeni GitHub sürüm dosyalarında hata verdi; liste uygulama güncellemesiyle aynı indiriciden iner.
- **Otomatik doldurma** (`autofill/phone`): ayrı süreçte (`:doldur`) çalışır, motoru açmaz. Köprünün ayrı ekranında Android hiçbir hizmete
  ekran yapısını vermiyor (kendi odağı var); hizmet `PhoneAutofillServiceTest` ile denenir, uçtan uca deneme ana ekranda elle yapılır.

## 0.69.0 parola hızı, geçiş anahtarları, sızıntı ölçümü

- **Parola hızı** (`passwords/DataKeyCipher`): her alan ayrı ayrı anahtar deposunda çözülüyordu ve içe aktarırken her yeni kayıtta bütün liste
  baştan çözülüyordu. Artık kayıtlar yazılımda AES-256-GCM veri anahtarıyla şifrelenir, yalnızca o anahtar anahtar deposuyla sarılır. Telefonda
  300 kayıt: içe aktarma 0,37 sn, listeleme 0,39 sn, eski 20 kaydın dönüştürülmesi 1,25 sn (`PasswordSpeedTest`).
- **Geçiş anahtarları** (`passkeys/`): Android 14+ sağlayıcısı. ES256, doğrulama belgesi "none", sayaç 0 (anahtar eşitlenebilir). Site adını
  yalnızca Google'ın yayımladığı listedeki tarayıcılar ve kendimiz söyleyebilir; uygulamalar `assetlinks.json` ile doğrulanır. Motorun Android'e
  köken bildirebilmesi için `CREDENTIAL_MANAGER_SET_ORIGIN` gerekir. Yanıtlar bağımsız `webauthn` kitaplığıyla doğrulandı; gerçek bir sitede uçtan
  uca deneme, hizmetin telefon ayarından açılmasını ve kimlik doğrulamayı istediği için elle yapılmalıdır.
- **Yüklü uygulama taraması** (`reflex/scan/AppScan`): hepsinde ad ve sertifika, mağaza dışındakilerde dosya taraması. 128 uygulama ~16 sn.
- **Sızıntı ölçümü** (telefonda, mobil veri): yerel bir SOCKS sunucusu VPN sunucusu olarak eklendi ve tarayıcının kullanıcı kimliğine ait bütün
  soketler saniyede ~5 kez okundu. VPN açıkken tünel dışına 0 hedef (kapalıyken 5), sunucu ölünce sayfa açılmıyor, WebRTC ve DNS sızmıyor. Gizli
  sekmede Tor: bağlanılan 2 hedefin ikisi de Tor rölesi; WebRTC ve DNS sızmıyor.
- **Eşitleme**: `f` koleksiyonu (adres, kart, geçiş anahtarı) eklendi; `FormSyncTest` iki veritabanı arasında dener.

## 0.70.0 köprü ekranı, gizli bölüm, sitelerde geçiş anahtarı

- **Geçiş anahtarları** (`helper/passkeys.js`, `passkeys/PagePasskeys`): 0.69.0'da motor isteği Android'e soruyordu. Android'de sağlayıcı ayarı
  otomatik doldurma ayarından ayrıdır; "tercih edilen hizmet" biz görünürken bile boş kalabiliyor. Artık `navigator.credentials` önce uygulamada
  karşılanır, karşılanmazsa motora geçer. Köken yalnızca eklentinin gördüğü adresten alınır, `rpId` ortak sonek listesiyle denetlenir, yalnızca üst
  sayfa ve https. "conditional" istekler motora bırakılır. webauthn.io'da kayıt ve giriş telefonda denendi; parmak izi adımı testte atlandı.
- **Motorun `ActivityDelegate`i** hiç verilmemişti: Google üzerinden açılan pencere (güvenlik anahtarı, başka cihaz) açılamıyordu. Eklendi, denenmedi.
- **Köprü** (`bridge/EdgeLight`, `BridgeOverlay`): ekran oturum sürerken değişir, açık uygulama `am display move-stack` ile taşınır. Canlandırma
  yalnızca iş sürerken çalışır (30 kare/sn).
- **Gizli bölüm** (`security/RecentsPrivacy`): Android 13+ `setRecentsScreenshotEnabled`, öncesinde arka plana geçerken `FLAG_SECURE`.
- **Uygulama kayıtları** (`passwords/AppLinks`): bağ paket adı ve imza ile tutulur. İki ekranlı girişler `FLAG_DELAY_SAVE` ile birleştirilir
  (`PhoneAutofillServiceTest`).

## 0.71.0 DNS dürüstlüğü, sayfaya göre menü, kalan reklamlar

- **DNS** (`network/SecureDns`): TRR yedekli kipte (2) sessizce telefonun DNS'ine dönüyordu. Yardımcı parça `browser.dns.resolve` ile önbelleksiz
  sorup `isTRR` bilgisini verir; durum ayarlarda görünür. Hizmetlerin adı telefonun DNS'inde engelliyse kip 3 açılamaz, bu yüzden
  `network.trr.bootstrapAddr` verilir. Filtre, adın 0.0.0.0/127.0.0.1/:: dönmesinden anlaşılır; "yalnızca https" hatasında da bakılır.
  Telefonda denendi: çalışan DNS, ulaşılamayan DNS (yedekli ve yalnızca güvenli), 0.0.0.0 dönen ad. Gerçek NextDNS profiliyle denenmedi.
- **Engelleme sayfası**: kuralın listesi `yerine/reverselookup.js` ile etkin listelerin metninde aranır; uBlock'un işçi süreci yine yok.
- **Menü** (`ui/components/PageKind`): sayfa türü yapısal veriden (ld+json, og:type) ve sayfanın durumundan; site listesi yok.
- **Reklam** (`reflex-engine/src/reklam.js`): liste kurallarının göremediği, sitenin kendi sunucusundan gelen reklamlar etiketinden tanınır.
  sondizi.com (bahis afişi), selcukflix.app (oynatıcı öncesi video) ve dizilla27.com (boş kutular) ile telefonda denendi.
- **Motor bileşeninin eksiği**: `PromptFeature` uyarı penceresini sekme değişince her zaman kapatmıyordu; `BrowserActivity` kapatır.
