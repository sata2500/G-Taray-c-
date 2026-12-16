## G-Tarayıcı 0.32.0 — Eşitleme, eklentiler, indirme yöneticisi ve haber akışı

**Cihazlar arası eşitleme**
- Yeni: Ayarlar → Genel → Cihazlar arası eşitleme. Yer imleri, kayıtlı parolalar ve profiller telefonlarınız arasında kendiliğinden eşitlenir. Geçmiş isteğe bağlıdır (varsayılan kapalı).
- Her şey telefonda şifrelenir; eşitleme sunucusu kendi Cloudflare hesabınızda çalışır ve yalnızca okunamayan kayıtlar görür. İkinci cihazı QR kodla bağlarsınız. Kurulum rehberi: `tools/sync-server/README.md`.

**Bütün Firefox eklentileri**
- Masaüstü eklentileri de kurulabiliyor: eklentinin sayfasında menüden "Eklentiyi kur", ya da Eklentiler ekranında "Tüm Firefox eklentileri", "Bağlantı ya da adla kur" ve "Dosyadan kur (.xpi)".
- Kurmadan önce eklentinin Android'de çalışmayacak bölümleri gösterilir.

**İndirme yöneticisi**
- İndirmeler İndirilenler/G-Tarayıcı içinde Videolar, Müzik, Belgeler, Resimler, Arşivler, Uygulamalar ve Diğer klasörlerine ayrılır.
- Duraklatılan ya da yarıda kalan indirme, uygulama kapanıp açılsa da kaldığı yerden sürer; bağlantı kopunca bekler ve kendiliğinden devam eder.
- Hızlı indirmede boşalan bağlantı en büyük parçayı paylaşır. Yalnızca Wi-Fi ve bağlantı sayısı ayarları eklendi.

**Ana sayfada haber akışı**
- İsteğe bağlı (varsayılan kapalı): Senin için, Gündem, Dünya, Ekonomi, Teknoloji, Bilim ve Spor konularında Türk ve uluslararası haber kaynaklarından akış. Gizli sekmede gösterilmez.
