# G-Tarayıcı

**Gizli. Hızlı. Sade.** — Android için gizlilik odaklı, açık kaynak bir internet tarayıcısı.

G-Tarayıcı, Mozilla'nın **GeckoView** motoru üzerine kuruludur. Amacı, kurduğunuz anda hiçbir ayar yapmadan
sizi koruyan, reklamsız ve hızlı bir tarama deneyimi sunmaktır.

> Durum: **v0.39.0** — yol haritasındaki özelliklerin neredeyse tamamı hazır; sürümler kalıcı anahtarla imzalanır ve
> uygulama içinden güncellenir.

## Özellikler

### Gizlilik (kurduğunuz anda açık)
- **Reflex reklam engelleme motoru** uygulamanın içindedir (ayrı eklenti yok); uBlock Origin'in açık kaynak çekirdeği ve
  filtre listeleriyle, internetsiz ve gizli sekmelerde de çalışır
- **Karanlık siteler**: Dark Reader'ın açık kaynak çekirdeğiyle; parlaklık, sıcak ton, tam siyah ve site bazında kapatma
- Sıkı izleyici ve parmak izi koruması, yalnızca HTTPS, Global Privacy Control
- **Çerez onay pencerelerini otomatik reddetme**
- URL'lerdeki izleme parametrelerinin temizlenmesi
- **Güvenli DNS (DNS-over-HTTPS):** Cloudflare, Quad9, AdGuard, Mullvad, NextDNS veya özel adres; katı mod
- WebRTC IP sızıntısı koruması
- **Gizli sekmelerde Tor (isteğe bağlı):** Tor bağlı değilken gizli sayfa açılmaz; engelli ağlar için Snowflake ve kendi
  köprüleriniz (obfs4, WebTunnel). IP'yi gizler, Tor Browser kadar anonimlik sağlamaz
- Gizlilik dostu varsayılan arama motoru (DuckDuckGo)

### Profiller ve kilit
- **Kullanıcı profilleri:** her profilin çerezleri, oturumları, sekmeleri, geçmişi ve yer imleri tamamen ayrıdır
- Araç çubuğundan tek dokunuşla profil değiştirme
- **Kilitli profiller:** parmak izi, yüz, cihaz ekran kilidi veya **uygulamaya özel parola/PIN**
  (PBKDF2-SHA256, 600.000 tur; 5 hatalı denemede 30 sn, sonrasında katlanarak artan bekleme)
- İsteğe bağlı **kilitli gizli sekmeler**; gizli sekmelerde ekran görüntüsü engeli

### Eklentiler
- Firefox Eklentileri (addons.mozilla.org) sitesinden doğrudan eklenti kurma
- Eklenti yönetimi: aç/kapat, gizli sekmelerde çalıştır, ayarlar, kaldır; günlük otomatik güncelleme
- Eklenti panelleri menüden alttan açılan sayfada

### Medya ve YouTube
- **G Oynatıcı:** sayfadaki ve indirilen videolar için oynatıcı; basılı tutup kaydırarak hız, konuşmayı öne çıkarma
  (müziği kısma), ses yükseltme, gece modu, ekolayzır, A–B tekrarı, uyku zamanlayıcısı, altyazı boyutu ve gecikmesi
- **Arka planda oynatma:** uygulamadan çıkınca veya ekran kapanınca YouTube çalmaya devam eder
- Bildirim ve kilit ekranında medya kontrolleri
- **Resim içinde resim:** video oynarken uygulamadan çıkınca (tam ekran gerekmeden) küçük pencerede yalnızca video
  gösterilir; pencerede önceki / oynat-duraklat / sonraki düğmeleri. Yüklü web uygulamalarında (WebAPK) da çalışır.
- Bildirim ve kilit ekranında YouTube için **önceki/sonraki** düğmeleri; oynatma listesinde ekran kapalıyken sonraki videoya geçiş
- **SponsorBlock:** sponsor ve tanıtım bölümlerini otomatik atlar (video kimliği gizlilik korumalı sorgulanır)
- **YouTube video/ses indirme:** 1080p'ye kadar MP4 (görüntü + ses cihazda birleştirilir), M4A veya Opus ses; görüntü ve ses
  çok bağlantıyla aynı anda iner, aynı anda 3 indirme sürer, kopan bağlantı ve süresi dolan adres kendiliğinden toparlanır

### Kasa ve kütüphane
- **Şifreli kasa:** dosyalar telefonda şifreli saklanır, parmak izi ya da parolayla açılır; gizli sekme indirmeleri
  doğrudan kasaya gidebilir
- **Görüntüleyici:** PDF, EPUB, FB2, çizgi roman (CBZ), Word/Excel/PowerPoint ve OpenDocument metni, video, ses, görsel
- **Kütüphane ve sesli okuma:** kaldığın yeri hatırlar; kitapları telefonun konuşma motoruyla, ekran kapalıyken de okur

### Ana sayfa ve hesaplar
- İsteğe bağlı **haber akışı**: Türkçe kaynaklar, konu seçimi; neyi okuduğun yalnızca telefonda kalır
- Hava durumu, sık ziyaret edilen siteler
- **Google ile oturum açma** (profil adı ve resmi) ve kendi sunucunda **uçtan uca şifreli eşitleme**
  ([`tools/sync-server`](tools/sync-server))

### Web uygulamaları (PWA)
- **Gerçek uygulama olarak yükleme (WebAPK):** Chrome'daki gibi, site cihazda üretilen ve cihaza özel anahtarla
  imzalanan küçük bir APK olarak yüklenir. Uygulama çekmecesinde kendi adı ve simgesiyle görünür, ayarlardan
  kaldırılabilir, tarayıcı arayüzü olmadan kendi penceresinde açılır. Hiçbir sunucuya veri gönderilmez.
- İstenirse yalnızca ana ekran kısayolu

### İndirme yöneticisi
- Çok bağlantılı (8 parça) hızlı indirme; kopan bağlantı kaldığı yerden sürer; duraklat / sürdür / iptal / yeniden dene
- **Oynayan videoyu algılama:** sayfada video bulununca üç nokta menüsünün başında (web uygulamalarında asistanda) indirme çıkar; video adresinden değil, sunucunun
  bildirdiği içerik türünden tanınır. Oynatıcının çerez ve başlıklarıyla indirilir, kalite seçilebilir
- HLS ve DASH akışları kaldığı yerden sürer; süresi dolan parça adresleri yenilenir, ses ve görüntü tek MP4 olur
- **Sayfadaki indirilebilirler:** video, video akışı (HLS ve DASH, AES-128 dahil), ses, belge, arşiv, uygulama dosyası ve
  büyük görseller bulunur, türüne göre gruplanır, boyutlarıyla gösterilir; gömülü oynatıcılar da taranır
- Sayfadaki indirme bağlantıları da hızlı indiriciyi kullanır; site çerezleri ve tarayıcı VPN'i geçerlidir

### Tarayıcı VPN'i
- Yalnızca G-Tarayıcı'nın trafiği şifrelenir; cihaz VPN izni gerekmez, diğer uygulamalar ve VPN'ler etkilenmez
- Çekirdekler ayrı bir **VPN bileşeni** paketinde gelir (~20 MB); VPN'i kullanmayanlar indirmez. Bileşen ilk
  kullanımda GitHub sürümünden indirilir ve yalnızca G-Tarayıcı'nın anahtarıyla imzalıysa kabul edilir
- **OpenVPN** (.ovpn; kullanıcı adı/parola, tls-auth, tls-crypt, comp-lzo dahil): gerçek OpenVPN 2.7 istemcisi,
  telefonun VPN izni yerine kullanıcı alanı ağ yığınına (gVisor) bağlanır
- Dahili sing-box çekirdeği: **VLESS (Reality dahil), VMess, Trojan, Shadowsocks, Hysteria2, TUIC, WireGuard,
  SOCKS5 ve HTTP(S) vekil**
- Sunucu ekleme: kopyalanan bağlantı, QR kod, `.ovpn` / `.conf` / `.json` dosyası veya abonelik adresi; eklemeden
  önce ön izleme ve ad verme; sunucuları yeniden adlandırma, dokunduğun sunucuya bağlanma, bağlanınca çıkış ülkesi ve gecikme
- Desteklenmeyenler: IKEv2/IPsec, L2TP, PPTP, OpenVPN TAP
- Bağlantı testi (çıkış IP'si, ülke, gecikme), günlük görüntüleme
- Bağlantı koparsa trafik doğrudan internete düşmez (sızıntı koruması)

### Temel tarama
- Tek elle kullanım için alttan adres çubuğu; yer imleri ve geçmişten anlık öneriler
- Hareketler: adres çubuğunu kaydırarak sekme değiştirme, aşağı çekerek yenileme, sekmeyi yana kaydırarak
  kapatma ("Geri al" ile), sekme sayacına ve adres çubuğuna uzun basınca hızlı menüler
- Kaydırınca gizlenen adres çubuğu; kullanılmayan sekmelerin uyutulması (bellek ve pil tasarrufu)
- Ana sayfada sık ziyaret edilen siteler ve yer imleri; klasörlü, düzenlenebilir yer imleri; gün gün gruplanmış geçmiş
- Kategorili ve aranabilir ayarlar, ilk açılışta kısa tanıtım
- **Site bilgisi:** bağlantı durumu, engellenen izleyiciler, siteye özel izleyici koruması, site verilerini ve
  izinlerini sıfırlama
- Önizlemeli sekme ekranı, gizli sekmeler, sayfada bul, masaüstü sitesi modu
- **Sekme grupları:** adlandırılmış, renkli, daraltılabilir gruplar (profile özel, kalıcı); gruptaki bir sekmeden
  açılan bağlantılar aynı gruba katılır
- **Okuma görünümü:** makaleleri reklamsız, sade bir sayfada okuma; yazı tipi, boyut ve açık/sepya/koyu renk
- **Sayfa çevirisi:** Firefox'un çeviri sistemi; tamamen cihazda yapılır, sayfa metni hiçbir sunucuya gönderilmez
- **QR kod tarayıcı:** adres çubuğundan ve menüden; görüntü cihazda işlenir
- **Uygulama içi güncelleme:** yeni sürümler GitHub Releases'tan denetlenir, imzası doğrulanır ve tek dokunuşla kurulur
- Geçmiş, yer imleri, indirme yöneticisi; site izinleri, dosya yükleme, tam ekran video
- Açık/koyu/sistem teması (Android 12+ dinamik renkler), varsayılan tarayıcı olabilme
- **Anlaşılır mesajlar:** hatalar Türkçe ve ne yapılacağını söyler; silmelerde "Geri al", indirmelerde kalan süre ve
  "Aç", internet kesilince/gelince bilgi, yazarken denetim; bir özelliği ilk kullanırken tek seferlik ipuçları
- **Sorun bildirme:** Menü › Sorun bildir — gönderilecek metni önce görürsünüz; GitHub'da hazır bildirim açılır ya
  da dosya olarak paylaşılır. Tanılama kaydı yalnızca cihazda tutulur ve kişisel bilgiler maskelenir; çökme sonrası
  bildirmek isteyip istemediğiniz sorulur, hiçbir şey kendiliğinden gönderilmez

## Yol haritası

| Aşama | İçerik | Durum |
|---|---|---|
| 1. Temel | GeckoView, sekmeler, adres çubuğu, geçmiş, yer imleri, gizli mod, indirmeler | ✅ |
| 2. Profiller | Ayrı veri alanlı profiller, biyometrik kilit | ✅ |
| 3. Gizlilik | Reflex motoru, eklentiler, çerez pencereleri, güvenli DNS | ✅ |
| 4. Medya | Arka planda oynatma, resim içinde resim, YouTube indirme, SponsorBlock | ✅ |
| 5. PWA | Bağımsız pencere ve cihazda üretilen gerçek APK (WebAPK) | ✅ |
| 6. VPN | sing-box ile tarayıcıya özel VPN | ✅ · Profile özel VPN ⏳ |
| 7. Kullanışlılık | Sayfada bul, okuma modu, çeviri, QR okuyucu, sekme grupları, uygulama içi güncelleme | ✅ |
| 8. Dağıtım | Kalıcı imza anahtarı (anahtar döndürmeli), GitHub Actions ile otomatik sürüm | ✅ |

**Bilinen sınırlamalar:** VPN ve DNS ayarları tüm profiller için ortaktır (GeckoView tek bir ağ yapılandırması kullanır).
VPN açıkken telefondaki başka bir uygulama da tarayıcının yerel vekil kapısını kullanabilir (GeckoView, SOCKS vekilinde
parola desteklemez); güvenmediğiniz uygulamalar varsa VPN'i yalnızca gerektiğinde açın.
WebAPK yüklemek için G-Tarayıcı'ya bir kez "bilinmeyen uygulamaları yükleme" izni verilmelidir.

## Teknoloji

| Bileşen | Sürüm |
|---|---|
| Tarayıcı motoru | GeckoView 162 |
| Mozilla Android Components | 162.0.2 |
| Dil | Kotlin 2.5 |
| Arayüz | Jetpack Compose (BOM 2026.12) + Material 3 Expressive (1.5) |
| Veritabanı | Room 2.8 |
| VPN çekirdeği | sing-box 1.14, OpenVPN 2.7.10 (OpenSSL 3.5 LTS) + Go/gVisor köprüsü |
| Tor | tor-android 0.4.9 (BSD-3), köprüler için IPtProxy 5.11 |
| YouTube çözümleme | NewPipe Extractor 0.27 |
| Reklam engelleme | Reflex motoru (uBlock Origin 1.78 çekirdeği, `reflex-engine/`) |
| Derleme | Gradle 9.9, Android Gradle Plugin 9.5 |
| Android | En az Android 9 (API 28), hedef Android 17 (API 37) |

## Proje yapısı

```
app/src/main/java/com/gtarayici/browser/
├── GTarayiciApplication.kt   # Uygulama başlangıcı, sekmelerin geri yüklenmesi
├── Components.kt             # Motor, durum deposu ve kullanım senaryoları (tek örnek)
├── MainActivity.kt           # Tarayıcı özellikleri (oturum, indirme, istemler, izinler…)
├── data/                     # Room veritabanı: profiller, geçmiş, yer imleri
├── diagnostics/              # Tanılama kaydı, gizlilik filtresi, çökme raporu, sorun bildirme
├── downloads/                # Çok bağlantılı indirme yöneticisi, HLS
├── feed/                     # Haber akışı
├── passwords/                # Parola yöneticisi
├── reading/                  # Kütüphane ve sesli okuma
├── sync/                     # Uçtan uca şifreli eşitleme
├── vault/                    # Şifreli kasa
├── viewer/                   # Belge ve medya görüntüleyici
├── engine/                   # Gecko tercihleri
├── extensions/               # Eklenti yönetimi (yerleşik parçalar, AMO)
├── media/                    # Medya bildirimi ve arka planda oynatma servisi
├── profiles/                 # Profil yönetimi
├── qr/                       # QR kod tarayıcı (CameraX + ZXing)
├── reader/                   # Okuma görünümü ayarları
├── search/                   # Arama motorları ve adres çubuğu girdisi
├── security/                 # Uygulama, profil ve gizli sekme kilidi
├── settings/                 # Uygulama ayarları
├── tabs/                     # Sekme grupları
├── thumbnails/               # Sekme önizlemeleri
├── tor/                      # Gizli sekmeler için Tor: bağlantı, köprüler, sızıntıyı önleyen yönlendirme
├── translate/                # Sayfa çevirisi
├── update/                   # Uygulama içi güncelleme
├── vpn/                      # sing-box tabanlı tarayıcı VPN'i ve bağlantı ayrıştırıcı
├── webapp/                   # Yüklenen web uygulamaları (PWA) penceresi
├── webapk/                   # WebAPK üretimi: ikili manifest yamalama, imzalama, yükleme
├── youtube/                  # YouTube indirme ve birleştirme
└── ui/                       # Compose arayüzü: designsystem/ (ortak bileşenler), feedback/ (mesajlar,
                              #   hatalar, ipuçları), navigation/, controller/, screens/, theme/
app/src/main/assets/extensions/
├── reflex/                   # Reklam engelleme motoru (üretimi: reflex-engine/build.mjs)
├── dark/                     # Karartma motoru (üretimi: dark-engine/build.mjs)
└── helper/                   # Arka planda oynatma, resim içinde resim, medya kontrolleri, SponsorBlock
webapk-shell/                 # Cihazda kişiselleştirilen 8 KB'lık WebAPK şablonu (saf Java)
vpn-core/                     # VPN bileşeni: yalnızca VPN çekirdeklerini taşıyan kodsuz paket
baselineprofile/              # Baseline Profile üreticisi ve açılış ölçümü (macrobenchmark)
docs/TEST_PLAN.md             # Cihaz üzerinde baştan sona test planı
native/ovpn-bridge/           # OpenVPN ↔ kullanıcı alanı ağ yığını ↔ SOCKS5 köprüsü (Go)
```

## Derleme

Gereksinimler: JDK 21, Android SDK (platform 37.2, build-tools 37) ve VPN çekirdeği için Go 1.26+.

```bash
# VPN çekirdeklerini bir kez derleyin (vpn-core/src/main/jniLibs); ikili dosyalar repoya eklenmez
./scripts/build-singbox.sh
ANDROID_NDK_ROOT=/yol/android-ndk ./scripts/build-openvpn.sh   # OpenVPN + köprü (NDK gerekir)
```

```bash
# Hata ayıklama sürümü
./gradlew assembleDebug

# Optimize edilmiş sürüm ve VPN bileşeni
./gradlew :app:assembleRelease :vpn-core:assembleRelease
```

### Baseline Profile (açılış hızı)

Uygulamayla birlikte önceden derlenmiş kod profili gelir (`app/src/release/generated/baselineProfiles/`). Yeniden
üretmek veya açılışı ölçmek için bağlı bir telefonda:

```bash
./gradlew :app:generateBaselineProfile
./gradlew :baselineprofile:connectedBenchmarkReleaseAndroidTest
```

Ölçüm, ayrı paket adlı bir kopyayla (`com.gtarayici.browser.benchmark`) yapılır; telefonda kurulu asıl uygulamaya
dokunulmaz.

Her işlemci mimarisi için ayrı APK üretilir (`app/build/outputs/apk/`). Günümüz telefonlarının
neredeyse tamamı için doğru dosya `app-arm64-v8a-release.apk` dosyasıdır.

### İmzalama ve sürüm yayınlama

Sürümler kalıcı bir RSA 4096 anahtarıyla, APK İmza Şeması v3 ve **anahtar döndürme zinciri**
([`signing/lineage.bin`](signing/README.md)) kullanılarak imzalanır. Anahtarın kendisi **asla repoya eklenmez**.

```bash
./gradlew :app:assembleRelease
GT_KEYSTORE_FILE=/yol/gtarayici-release.p12 GT_KEYSTORE_PASSWORD=... scripts/sign-release.sh dist
```

`app/build.gradle.kts` içindeki `versionName` değiştiğinde GitHub Actions
([`.github/workflows/release.yml`](.github/workflows/release.yml)) yerel kütüphaneler dahil her şeyi derler, test eder,
imzalar ve GitHub Releases'ta yayınlar. Sürüm notları `.github/release-notes.md` dosyasından alınır.
Gerekli depo gizli değişkenleri: `GT_KEYSTORE_BASE64`, `GT_KEYSTORE_PASSWORD`.

### Otomatik bakım

- **NewPipe güncellemesi** ([`.github/workflows/newpipe-update.yml`](.github/workflows/newpipe-update.yml)): her gece
  NewPipe Extractor'ın yeni sürümüne bakar; varsa yükseltir, gerçek YouTube videolarıyla indirme testini çalıştırır,
  geçerse yeni sürümü kendiliğinden yayınlar, geçmezse hata kaydı açar.
- **Anonim sorun bildirimi** ([`tools/report-relay`](tools/report-relay/README.md)): uygulamadaki "Sorun bildir"
  ekranından gelen raporlar, hesap gerektirmeden GitHub'da hata kaydı olarak açılır (Cloudflare Worker aracısı;
  `GT_REPORT_RELAY_URL` depo değişkeni).

## Lisans

G-Tarayıcı, [GNU Genel Kamu Lisansı v3.0](LICENSE) (GPL-3.0-or-later) ile lisanslanmış özgür bir yazılımdır.
GeckoView ve Mozilla Android Components MPL-2.0; sing-box, NewPipe Extractor ve uBlock Origin GPL-3.0; Dark Reader ve jsoup MIT;
OpenVPN GPL-2.0 (OpenSSL istisnasıyla; uygulamayla birleştirilmez, ayrı bir program olarak çalıştırılır), OpenSSL Apache-2.0, WireGuard-go/gVisor MIT/Apache-2.0, ZXing ve CameraX Apache-2.0 lisanslıdır. Konuşmayı ayıklayan [DPDFNet](https://github.com/ceva-ip/DPDFNet) modeli ve onu çalıştıran LiteRT de Apache-2.0 lisanslıdır.
