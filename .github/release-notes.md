## G-Tarayıcı 0.39.0 — Baştan sona bakım

Bu sürümde görünen büyük bir yenilik yok; uygulamanın bütün bölümleri tek tek gözden geçirildi, bulunan hatalar düzeltildi ve tüm bileşenler güncellendi.

### Güvenlik
- Uygulama parolaları daha güçlü saklanıyor (600.000 tur). Eski parolanız aynen çalışır, ilk girişte kendiliğinden yükseltilir.
- Hatalı parola denemesinden sonraki bekleme süresi artık telefonun saati değiştirilerek ya da yeniden başlatılarak atlatılamıyor.
- Yeni yedekler daha güçlü şifreleniyor; eski yedekler de açılıyor.
- Uygulama güncellemesi indirildikten sonra dosyanın özeti ve imzası daha sıkı denetleniyor.
- VPN sunucu bilgileri bağlantı kapanınca telefondaki geçici dosyalardan siliniyor.

### İndirmeler ve video
- Yarım kalan ya da sunucunun yanlış parça gönderdiği indirmeler artık "tamamlandı" görünmüyor; kaldığı yerden sürüyor.
- Ortasında biçim değiştiren video akışları doğru kaydediliyor; akış indirme daha akıcı.
- SponsorBlock, hızlı video geçişlerinde önceki videonun bölümlerini yeni videoda atlamıyor.
- Ekran kapalıyken Wi-Fi'nin uyanık tutulması eski Android sürümlerinde de çalışıyor.

### VPN
- Wi-Fi ve mobil veri arasında geçince bağlantı denetleniyor, koptuysa kendiliğinden yeniden kuruluyor.
- Daha fazla bağlantı biçimi: parolasında "+" olanlar, WebSocket erken veri, Shadowsocks eklentileri, WireGuard canlı tutma.

### Kitap ve belgeler
- Eski Türkçe altyazı, metin ve CSV dosyalarında ş, ğ, ı harfleri doğru görünüyor.
- Yeni biçimli EPUB'larda bölüm adları geliyor; bozuk karakter içeren kitaplar da açılıyor.
- Sesli okuma son cümlede hata alırsa takılı kalmıyor.

### Diğer
- **Android 17:** modem arayüzü ya da yazıcı gibi ev ağındaki sayfalar için gereken izin soruluyor; önceden bu sayfalar açılmıyordu.
- Bağlantı kopukken yüklenemeyen haber görselleri sonradan yeniden deneniyor.
- Haber konularının arkasındaki köşeli kutu kaldırıldı.
- Kitap, belge ve haber ekranlarında kaydırma sırasında gereksiz çizimler azaltıldı.

### Güncellenen bileşenler
Tarayıcı motoru (GeckoView 162), uBlock Origin 1.78.0, NewPipe Extractor 0.27.2, sing-box 1.14.10, OpenVPN 2.7.10 ve OpenSSL 3.5.10, Media3 1.11.2, Kotlin 2.5.0, Gradle 9.9.4.
