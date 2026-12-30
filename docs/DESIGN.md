# G-Tarayıcı tasarım dili

Bu belge, `docs/UI_REVIEW.md`'deki bulgulara dayanan tasarım dilidir. 2026-11-21'de ana sayfa, menü ve ayarlar
üzerindeki önizlemeyle onaylandı ve uygulamanın tamamına yayılıyor.

## 1. Ses

**Sade, güvenli, sıcak, modern.** Tarayıcıda içerik ön plandadır; arayüz geri çekilir:

- Ekranda aynı anda tek bir "ana eylem" vurgulanır; geri kalan her şey sakin yüzey tonlarındadır.
- Renk, durumu anlatmak için kullanılır (gizli mod moru, güvenli/güvensiz, açık/kapalı), süs için değil.
- Metinler kısa, doğal Türkçe; teknik terim yalnızca ayrıntıda.
- Güven hissi: gizlilik korumasının açık olduğu sakin ama görünür biçimde hatırlatılır.

## 2. Material 3 Expressive — doğrulanmış durum

| Özellik | Material 3 1.4.0 (şu an, BOM 2026.09.00) | Material 3 1.5.0 (BOM 2026.11.01) |
|---|---|---|
| `MaterialTheme(motionScheme = …)` parametresi | var | var |
| `MotionScheme.standard()` / `expressive()` | **dahili** (`$material3`), uygulamadan çağrılamaz | **genel** API |
| `ButtonGroup`, `FloatingToolbar`, `WavyProgressIndicator`, `ToggleButton`, `SplitButton`, `MaterialShapes` | yok | var, **deneysel değil** |
| `LoadingIndicator` | yok | var, `@ExperimentalMaterial3ExpressiveApi` |
| Ayrı `MaterialExpressiveTheme` | yok | yok (Expressive, `MaterialTheme` + hareket şemasıyla gelir) |
| `PredictiveBackHandler` (activity-compose 1.13.0) | var | var |

(Doğrulama: ilgili AAR'ların `classes.jar`'ı `javap` ile incelendi.)

**Öneri:** Compose BOM'u **2026.11.01**'e (Material 3 1.5.0, Compose UI 1.13.0) yükseltmek ve:
- `MotionScheme.expressive()` — yaylı, hafif sekmeli geçişler (tüm uygulama)
- `WavyProgressIndicator` — sayfa yükleme ve uzun işler (indirme, bileşen kurulumu)
- `ButtonGroup` — menüdeki sayfa eylemleri satırı
- `MaterialShapes` — boş durum ve ana sayfa amblemi gibi az sayıdaki "karakter" anı

Deneysel `LoadingIndicator` yalnızca tek bir yerde (YouTube video bilgisi alınırken) ve tek bir sarmalayıcı bileşen
üzerinden kullanılır; deneysel API ileride değişirse tek bir dosya güncellenir.

## 3. Tasarım belirteçleri (`ui/designsystem/Tokens.kt`)

| Belirteç | Değerler |
|---|---|
| **Boşluk** | `xxs 2` · `xs 4` · `sm 8` · `md 12` · `lg 16` · `xl 24` · `xxl 32` · `huge 48` dp; ekran kenar boşluğu `lg` |
| **Şekil** | `xs 8` (çip, rozet) · `sm 12` (küçük kart, menü öğesi) · `md 16` (kart, kutucuk) · `lg 24` (sayfa kartı, bölüm) · `xl 28` (alt sayfa, iletişim penceresi) · `full` (arama kutusu, düğme) |
| **Yazı** | Material 3 yazı ölçeği; başlıklar `titleLarge`/`headlineSmall`, satır başlığı `bodyLarge`, açıklama `bodyMedium` + `onSurfaceVariant`, bölüm başlığı `labelLarge` + `primary` |
| **Yükseklik** | gölge yerine **ton**: zemin `surface`, bölüm kartı `surfaceContainerLow`, kutucuk `surfaceContainerHigh`, seçili `secondaryContainer` |
| **Dokunma alanı** | en az 48 dp (renk daireleri dahil) |
| **Simge** | Material Symbols "Rounded" ailesi (şu an Filled/Outlined karışık); satır simgeleri 24 dp, ton dairesi içinde 40 dp |
| **Hareket** | `MotionScheme.expressive()`: konum için yay (spatial), renk/opaklık için sönümlü yay (effects); tam ekran sayfalar 300–350 ms eşdeğeri; dokunsal geri bildirim: uzun basma, anahtar değişimi, kaydırarak kapatma eşiği |

## 4. Renk

- **Dinamik renk** (Android 12+) korunur: tarayıcı kullanıcının duvar kâğıdı tonunu alır.
- **Yedek marka paleti** (Android 9–11 ve dinamik renk kapalıyken): şu anki Google mavisine çok benziyor. Öneri:
  derin camgöbeği–yeşil bir marka tonu (güven + sakinlik; tohum `#00696D`). **Onaylandı.**
- **Gizli mod:** varsayılan olarak kullanıcının teması kalır, yalnız vurgular mordur ve adres çubuğunda "gizli" simgesi vardır; ayarlardan tüm arayüz mor yapılabilir ya da renk hiç değişmez (simge her zaman kalır). Tam mor görünümde `surfaceContainer*` tonları tamamlanır ve tüm metinlere içerik
  rengi garanti edilir (G1/G2'nin kökü).
- Karşıtlık: metin/zemin en az 4.5:1; renkler yalnızca `MaterialTheme.colorScheme` üzerinden (ekranlarda `Color(0x…)`
  yasak).

## 5. Hareket ve geçişler

- **Tam ekran sayfalar:** tek bir gezinme katmanı (`ui/navigation/OverlayHost`) — `AnimatedContent` ile sağdan kayarak
  + solarak giriş, geri dönüşte ters yön; `PredictiveBackHandler` ile Android 14+ öngörülü geri hareketinde sayfa
  parmakla birlikte küçülür/kayar.
- **Sekme ↔ sayfa:** sekme kartına dokununca kart ölçeğinden sayfaya büyüme (paylaşılan öğe geçişi); sekme ekranına
  dönüşte ters.
- **Sayfa yükleme:** adres çubuğunun altında ince `WavyProgressIndicator` (şu anki düz çizginin yerine).
- **Dokunsal:** uzun basma, kaydırarak kapatma eşiği, anahtar açma/kapama.

## 6. Ana sayfa, adres çubuğu ve cam görünüm ("Ada + Cam")

- **Cam yüzey** (`designsystem/Glass.kt`): yarı saydam dolgu, ince açık kenar, yumuşak gölge. Web sayfası GeckoView'ın
  ayrı yüzeyinde çizildiği için arkası gerçekten bulanıklaştırılamaz; sayfa üstündeki cam bu yüzden daha dolu
  (`GlassLevel.OverPage`), kendi duvar kâğıdımızın üstündeki cam daha saydamdır (`GlassLevel.OverBackdrop`).
- **Duvar kâğıdı** (`GlassBackdrop`): temadan gelen üç yumuşak renk lekesi; Android 12+ dinamik renkle cihaza uyar.
  Ana sayfa ve sekmeler ekranında kullanılır.
- **Yüzen adres çubuğu:** kenarlardan içeride cam hap. Solda geri (ana sayfada yeni sekme), ortada site simgesi ve
  alan adı, sağda sekme sayacı ve menü. Yükleme çizgisi camın alt kenarında. Sayfa kaydırılınca çubuk iner ve
  yerinde hiçbir şey kalmaz: sitelerin kendi düğmeleri de alttadır. Yukarı kaydırınca ya da kaymayan sayfada aşağı
  çekince çubuk geri gelir. Yalnız kısa video akışlarında küçük ok kalır; sitenin alt çubuğunun üstünde durur.
- **Ana sayfada arama:** büyük kutu yukarıdadır. Alt çubuk ikinci bir adres alanı göstermez; yeni sekme, yer imleri, ortada
  vurgulu arama (parmağın ulaştığı yer), indirilenler, sekmeler ve menü durur.
- Ana sayfa: tarih + selamlama, cam kutucuklarda sık ziyaret edilenler ve yer imleri, "Kaldığın yerden devam et",
  en altta sakin koruma çipi (dokununca gizlilik ayarları).
- **Çerçeve yok (0.53.0):** kart zeminden tonla ayrılır (koyuda daha açık, açıkta beyaz), ince çizgiyle değil. Harf arası
  açılmaz. Sayfanın üstündeki çubuk tamamen doludur; arkadaki yazı görünmez.
- **Menü:** üstte profil ve ayarlar, sayfa açıksa site başlığı ve dört yuvarlak eylem (İleri, Yenile, Kaydet, Paylaş). Altında
  yalnızca seçilen öğeler, başlıksız iki kartta (bu sayfa, tarayıcı); bölümler "Daha fazla"da. Renk yalnızca simgededir.
- **Sekmeler:** kartta site simgesi, sayfa başlığı ve kapat, altında boydan boya önizleme. Sayı bir kez, seçicide yazar; etkin
  sekmeyi çerçeve gösterir.
- **Uygulama simgesi:** uyarlanabilir simge korunur; ayrı bir **tek renkli (temalı) katman** eklenir.

## 7. Bileşenler (`ui/designsystem/`)

`AppScaffold` (sayfa iskeleti) · `SectionCard` + `SectionHeader` · `NavRow` (simge + başlık + açıklama + ok) ·
`SwitchRow` · `ChoiceRow` · `AppSheet` · `AppDialog` (yalnız geri alınamaz işler) · `EmptyState` (simge, başlık,
açıklama, eylem) · `LoadingState` · `ErrorState` (ne olduğu + ne yapılacağı + "Yeniden dene") · `AppButton` türleri ·
`AddFab` · `SearchField` · `Tile` (menü/ana sayfa kutucuğu) · `StatusChip` · `glass` + `GlassBackdrop` (cam yüzey).

Kurallar: ekranlarda elle `dp`/`Color` yok; her bileşenin açık/koyu/gizli/büyük yazı `@Preview`'u var; listelerde
`key` verilir, durum seçicileri dar tutulur.

### Reflex ve G Oynatıcı
- **Reflex**, bütün güvenlik ve gizlilik korumalarının ortak adıdır; yazımı her yerde "Reflex"tir. Yeri ayarlardaki "Reflex koruması" sayfası ve üç alt sayfasıdır; menü, ana sayfa ve tanıtım oraya götürür.
- **Bölüm gizle:** seçim sayfada, düğmeler uygulamanın çubuğundadır (adres çubuğunun yerinde). Site bu çubuğu göremez ve taklit edemez. Bütün sayfayı gizleyecek filtre kaydedilmez.
- **Filtrelerim:** kullanılamayan satır sessizce atılmaz, nedeni yazılır. Gizli sekmede eklenenler diske yazılmaz.
- **Tor:** bağlanana kadar gizli sayfanın yerinde yüzde ve bekleme nedeni görünür; bağlanamazsa nedeni ve çıkış yolu yazılır, sayfa hiçbir zaman sessizce Tor'suz açılmaz.
- **Koruma düzeyleri:** her düzeyin bedeli (hangi siteler etkilenebilir) hemen altında yazar; ayarlar tek tek değiştirilirse hiçbir düzey seçili görünmez.
- Uyarılar engellemez, sorar: varsayılan düğme güvenli seçenektir, "Yine de aç" ikincildir.
- **G Oynatıcı** isteğe bağlıdır; web videoları ile indirilen dosyalar aynı ekranı (`PlayerScreen`) kullanır. Denetimler videonun üstünde koyu cam gruplardır, ana düğme beyaz dairedir; yalnızca çalınan kısım ve açık olan özellikler vurgu rengindedir. İzlenen web videosunun adresi ve konumu saklanmaz.
- Ayarlar tek paneldedir (yatayda sağda, dikeyde altta); video görünür kalır. Ekrandaki düğmeler panelin ilgili sayfasını açan kısa yollardır.
- Basılı tutma 2× ile başlar; parmak kaldırılmadan sağa/sola kaydırmak hızı basamaklarla (0,25–4×) değiştirir, her basamakta titreşim olur. Çift dokunuş birikir. Ses hareketi telefonun sınırında bir an durur, sonra %200'e kadar yükseltir.
- **Konuşmayı öne çıkar:** müzik ve gürültü cihazda, DPDFNet'in en küçük modeliyle (huggingface.co/Ceva-IP/DPDFNet, `baseline.tflite`, olduğu gibi) ayıklanır (`player/sound`). Büyük ağ gerçek telefonda birkaç saniyede kapanıyordu; bir ağ sürekli yükte değil, gerçek tempoda (10 ms'de bir kare) ve yavaş çekirdekte ölçülerek seçilir. Şarkı sözü de insan sesidir, kalabilir; arayüz bunu söyler. Telefon yetişemezse kendiliğinden kapanır, ses kesilmez ve bu söylenir.
- Sayfanın üstüne video düğmesi konmaz: "Videoyu indir" ve "Oynatıcıda aç" menünün başındadır. Yüklü web uygulamalarında menü olmadığı için tek küçük düğme (asistan) vardır; dokunulmazsa soluklaşıp kenara çekilir.
- Oynatıcı kendiliğinden açılırken sayfanın videosu önce durdurulur (`takeover.js`), açılamazsa sayfaya geri verilir; ikisi hiçbir zaman birlikte oynamaz.
- Altyazı: yayının içindekiler ile dışarıdan gelenler (YouTube, sayfadaki `<track>` ve .vtt/.srt dosyaları) aynı menüdedir; telefonun altyazı görünümüyle yazılır. Seçilen dil ya da "kapalı" hatırlanır. Otomatik çeviri yalnızca istenince alınır; alınamazsa özgün dil gösterilir ve söylenir.

### Ayarların düzeni (0.48.0)
- **Giriş durumu söyler:** en üstte Reflex kartı, altında üç başlıkta konu sayfaları vardır. Satırın açıklaması içindekileri saymaz, o sayfanın şu anki halini yazar ("Güvenli DNS: Cloudflare").
- **Bir sayfa, bir konu:** sayfa bir iki ekranı geçerse bölünür. Yeni ayar `SettingsPage` ağacındaki konusuna eklenir; "Genel" ya da "Gelişmiş" gibi torba sayfa açılmaz.
- **Reflex'te sıra:** durum → düzey seçimi → tek tek ayarlar (reklam ve izleyiciler, zararlı siteler, kimlik ve izler). Kapalı korumalar adıyla yazılır.
- **Denetim seçimi:** aç/kapat → anahtar; iki üç kısa seçenek → satır içinde `SegmentedRow`; basamaklı değer → örnekli `StepsRow`; uzun liste → alttan açılan `ChoiceSheet`. Pencere yalnız yazı girişi ve geri alınamaz işler içindir.
- **Açıklama tek cümledir**, sonucu anlatır. Grubun tamamını ilgilendiren gizlilik bilgisi kartın altındaki nottadır. Kapalı ayarın simgesi soluktur.
- **Arama** satırı yerinde değiştirtir, bulunduğu yolu gösterir ve günlük sözcükleri de tanır ("şifre", "gece").

### Hareket ve geçişler (0.44.0)
- Bir sayfa, onu açan düğmeden gelir ve oraya döner: sekmeler sayaçtan büyür, seçilen sekme kartına yaklaşarak açılır, arama alttan yükselir, diğer sayfalar yandan kayar (`PageMotion`). Tam ekran geçişlerinde boyut animasyonu kullanılmaz; sayfa boş boyuttan, sol üst köşeden büyüyordu.
- **Kısa video akışı** (Shorts, Reels): sayfanın kökü kaymaz, videoyu site değiştirir. `gestures.js` bunu bildirir; yukarı kaydırınca çubuk gizlenir, video boydan boya olur, alttaki küçük ok çubuğu geri getirir.
- **Çekerek yenileme** (`PullGesture`): belirgin biçimde aşağı, yeterince uzun ve yavaş çekiş gerekir; kaydırmanın hemen ardından, çapraz ve iki parmakla çalışmaz. Sayfa `overscroll-behavior` ya da `overflow: hidden` ile reddederse hareket sitede kalır.

## 8. Geri bildirim

Tek mesaj kanalı (`ui/feedback/Messenger`): başarı / bilgi / uyarı / hata türleri, isteğe bağlı eylem ("Geri al",
"Aç", "Yeniden dene", "Ayarlar"), aynı anda tek mesaj, kuyrukta tekrarlar birleştirilir. Görünüm: alt araç çubuğunun
hemen üstünde, `lg` şekilli, türüne göre simgeli kart. Tüm `Toast`'lar kaldırılır.

## 9. Uygulama durumu (0.8.0)

| Konu | Durum |
|---|---|
| BOM 2026.11.01, `MotionScheme.expressive()`, yedek camgöbeği palet, temalı simge katmanı | Yapıldı |
| Belirteçler (`Tokens.kt`), `SectionCard`/`SectionHeader`/`NavRow`/`SwitchRow`, `Tile`/`TileGrid`/`StatusChip` | Yapıldı |
| `ListRow` (eskimiş `ListItem` yerine, 24 kullanım), `OverlayScaffold`, `AddFab`, `EmptyState` (simge + eylem), `LoadingState` (Expressive `LoadingIndicator`), `ErrorNotice` (ne oldu + ne yapılmalı + "Ayrıntılar"), `ColorSwatch`/`ColorPicker` (48 dp), `rememberFullSheetState` | Yapıldı |
| Tek gezinme katmanı `OverlayHost` (kayarak giriş/çıkış, `PredictiveBackHandler`) | Yapıldı. Not: test telefonu (vivo, OriginOS 6) geri hareketinin ilerlemesini uygulamaya iletmiyor; orada hareket tamamlanınca normal kapanış animasyonu oynar. Stok Android 14+ cihazlarda sayfa parmakla küçülür. |
| Ana sayfa, menü, ayarlar (tek veri modeli), sorun bildirme, tanılama ayarları | Yapıldı |
| Tek mesaj kanalı (`Messenger`): başarı/bilgi/uyarı/hata/ipucu, "Geri al", "Aç"; Android 13+ kopyalama onayı sisteme bırakılır | Yapıldı |
| `@Preview` | Tasarım sistemi bileşenleri, ana sayfa, mesaj kartı, hata bildirimi, ayar satırları, renk seçici, sorun bildirme önizlemesi (açık/koyu/%200 yazı). Uygulama bileşenlerine (`components`) doğrudan bağlı ekranlarda (sekmeler, VPN, eklentiler) önizleme yok — bunlar için önce durumun ekrandan ayrılması gerekiyor. |
| Ana sayfada tek arama noktası (alt çubukta arama kutusu yerine yalnızca sayaç ve menü) | **Yapılmadı** — alt çubuk hâlâ arama kutusunu gösteriyor |
| `WavyProgressIndicator` (sayfa yükleme), `ButtonGroup` (menü eylem satırı), sekme ↔ sayfa paylaşılan öğe geçişi | **Yapılmadı** — sonraki sürüme |
| `AppDialog`: yalnız geri alınamaz işler (veri temizleme, geçmişin tamamını silme, indirilen dosyayı silme, eklenti kaldırma) | Kural uygulandı; bileşen olarak ayrı sarmalayıcı yok (Material `AlertDialog`) |
