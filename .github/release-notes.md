## G-Tarayıcı 0.40.0 — Oynattığınız videoyu indirin

İndirme sistemi baştan ele alındı: tarayıcı artık videoyu siz oynatınca kendisi algılıyor.

### Video algılama
- Sayfada video oynatınca kenarda "Videoyu indir" düğmesi beliriyor. Dokununca kalite ve boyut seçip indiriyorsunuz. Düğme parmakla taşınabilir, Ayarlar'dan kapatılabilir.
- Video artık yalnızca adresine bakılarak aranmıyor: sayfanın oynatıcısının yüklediği dosyaya ve sunucunun bildirdiği türe bakılıyor. Adresinde ".mp4" yazmayan videolar ve adı gizlenmiş akışlar da bulunuyor.
- Dosya, oynatıcının kullandığı sayfa adresi, çerez ve başlıklarla isteniyor. Önceki sürümlerde sayfa adresi sunucuya ulaşmıyordu; tarayıcıda oynayıp "izin yok" diye inmeyen videoların bir nedeni buydu. Çerezler yalnızca ait oldukları sunucuya gidiyor.
- Aynı videonun kaliteleri listede ayrı ayrı görünmüyor, tek satırda seçiliyor.

### Daha sağlam indirme
- DASH yayınları da iniyor (önceden yalnızca HLS).
- Yayın indirmeleri artık duraklatılabiliyor; bağlantı kopsa ya da uygulama kapansa bile kaldığı yerden sürüyor. Önceden baştan başlıyordu.
- Parça adreslerinin süresi dolarsa kendiliğinden yenileniyor.
- Bir indirmenin bağlantısı tamamen geçersiz olursa inen kısım saklanıyor: sayfayı açıp aynı videoyu yeniden indirince kaldığı yerden sürüyor.
- Yayınlar oynatıcılarda ileri sarılabilen düzgün bir MP4 olarak kaydediliyor (önceden çoğu zaman .ts).
- Yayınlarda da kalan süre gösteriliyor.

Korumalı (DRM) videolar ve canlı yayınlar indirilemez; listede böyle oldukları yazıyor.
