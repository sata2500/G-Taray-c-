## Gerçek telefonda baştan sona deneme

Bu sürümdeki düzeltmelerin tamamı, uygulama gerçek bir telefonda cihaz köprüsüyle adım adım denenirken bulundu.

**Video ve ses**
- Dosyası açılırken hemen oynatılan videolarda küçük pencere, bildirimdeki düğmeler ve arka planda oynatma çalışır. Tarayıcı motorunun bir kusuru bu videoları görünmez yapıyordu.
- "Konuşmayı öne çıkar" yaklaşık üçte bir daha hızlı çalışır; denenen orta sınıf telefonda artık yetişemeyip kapanmıyor. Uygulama 7 MB küçüldü.

**VPN**
- WireGuard kullanırken site adları artık tünelin içinden çözülür. Önceden telefonun kendi DNS'inden soruluyordu, yani operatörünüz hangi sitelere girdiğinizi görebiliyordu.
- OpenVPN'de zayıf bağlantıda sayfaların saniyelerce beklemesi azaltıldı. Bunun için VPN ekranındaki "VPN bileşeni güncellemesi"ne bir kez dokunun.
- Birden çok yapılandırma dosyası birlikte eklenir, sunucular dosya adından anlaşılır adlar alır, aynı sağlayıcının giriş bilgileri kendiliğinden dolar.
- Yanıt vermeyen sunucu listede "Yanıt vermiyor" diye görünür. VPN günlüğünde kullanıcı adınız gizlenir.

**Tor**
- Tor açıkken gizli sekmedeki siteler telefonunuzdaki yerel hizmetleri yoklayamaz.

**Okuma**
- Kitaplarda satır sonu kelimeleri Türkçe hecelerden bölünür, dinleme çubuğu sayfanın renklerini alır.
- Okuma görünümü yazıyı başından gösterir. Okuma listesinde site adı başlığın altındadır, sekmeler ekranında yazının doğru resmi görünür.

**Arayüz**
- Büyük yazı boyutunda menü ve ana sayfa taşmaz, haber konuları ve renk seçici düzenlendi, arama önerileri Türkçe gelir.
- İndirme satırında hız ve kalan süre rahat okunur. PDF olarak kaydedilen sayfa, sayfanın başlığıyla adlandırılır.
- Ana ekran arama çubuğu eklenirken önizlemesi görünür. Onay kutuları ekran okuyucuda adıyla okunur.
- Ekranlar daha akıcı: arka plandaki renk geçişi artık her karede baştan boyanmıyor. Gerçek telefonda kaydırırken ekran kartının işi dörtte bir azaldı.
- Web uygulamalarının sayfa asistanında "Site ayarları"na dokununca açılan ayarlar ekrana gelir.

**Cihaz köprüsü**
- Gerçek telefonda ve mobil veride denendi; kopmalara dayanıklılığı artırıldı.
