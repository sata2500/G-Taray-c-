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

| # | Öneri | Kazanç | İş | Not |
|---|---|---|---|---|
| 1 | Açılıştaki işleri ölçüp ertelemek (`GTarayiciApplication.onCreate`, profilin eşzamanlı okunması) | Daha hızlı açılış | Orta | Açılış profili bunu çözmüyor (yukarıdaki ölçüm). Önce izleme kaydıyla (Perfetto) sürenin nereye gittiği bulunmalı |
| 2 | Testsiz paketlere test: data, library, profiles, qr, reader, thumbnails, translate, weather, webapp | Güncellemede bozulmayı önler | Orta | Önce veritabanı geçişleri |
| 3 | Oynatıcının "konuşmayı öne çıkar" modelini isteyince indirmek | İndirme ~9 MB küçülür | Az | İlk kullanımda internet gerekir |
| 4 | Tablet ve yatay ekran düzeni | Geniş ekranda iki sütun | Çok | Tablet kullanılacaksa |
| 5 | Klavye kısayolları (Ctrl+T, Ctrl+L, Ctrl+F…) | Bluetooth klavye ve masaüstü kipi | Az | |
| 6 | Bağımlılıklar için güvenlik uyarısı ve özet doğrulaması | Kötü niyetli güncellemeye karşı koruma | Az | Depo ayarı gerekir |
| 7 | Eski geçmişi süreyle silme ayarı (ör. 1 yıl) | Gizlilik, küçük veritabanı | Az | Varsayılan kapalı olmalı |
| 8 | Büyük dosyaları bölmek (`DownloadQueue` 1.070 satır vb.) | Bakım kolaylığı | Orta | Kullanıcı bir fark görmez |
| 9 | İngilizce arayüz | Başkalarıyla paylaşma | Çok | Yalnızca istenirse |
| 10 | LiteRT 2.x'e geçiş | Güncel kalmak | Orta | Konuşma ayırma yeniden sınanmalı |

## Yeni özellik fikirleri (0.53.0 incelemesi)

| # | Fikir | Kazanç | İş |
|---|---|---|---|
| 1 | Boş sekmeler birikmesin: hiç kullanılmamış yeni sekme kendiliğinden kapansın | Sekme listesi sade kalır | Az |
| 2 | Uzun süre açılmayan sekmeler "Arşiv"e geçsin | Yüzlerce sekmede düzen ve bellek | Orta |
| 3 | Kısa video izleme süresi ve günlük sınır (isteğe bağlı) | Dijital denge | Az |
| 4 | Sayfadaki bir görselin yazısını kopyalama ve çevirme (cihazda) | Ekran görüntüsü almadan metin | Orta |
| 5 | Sayfayı izle: fiyat ya da duyuru değişince bildirim | Elle yenilemeye gerek kalmaz | Orta |
| 6 | Sayfayı çevrimdışı saklama (resimleriyle tek dosya) | İnternetsiz okuma | Orta |
| 7 | Sayfada seçilen yere not ve vurgu | Araştırma, ders | Orta |
| 8 | Uzun sayfanın cihazda özeti | Hızlı okuma | Çok; küçük modelin Türkçesi önce ölçülmeli |
