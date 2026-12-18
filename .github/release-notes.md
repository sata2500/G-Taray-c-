## G-Tarayıcı 0.33.1 — Test bulgularının düzeltmeleri

**Kritik hatalar**
- Görüntüleyicide PDF açınca yaşanan çökme giderildi.
- İndirilenler listesi uygulama yeniden açılınca artık silinmiyor.
- Koyu temada ve gizli sekmede araç çubuğu ve menü okunuyor.
- Geri tuşu ana sayfaya ve önceki ekrana dönüyor.
- Okuma görünümü yeniden çalışıyor ve uygulamanın temasında açılıyor.
- Tek ortak kilit ekranı: uygulama parolası her kilitte çalışıyor; kilitli ayarlar ve şifreli yedek kimlik soruyor.
- Uygulamanın kendi "parola kaydedilsin mi?" penceresi.
- Ayarlarda arama yazarken alan kapanmıyor; dışarıdan açılan bağlantı uygulamayı küçük pencereye düşürmüyor.

**Tasarım ve davranış**
- Uygulamanın kendi hata sayfası (tema renkleriyle; yerel aygıtlar için http önerisi, VPN notu). Yerel ağ adresleri http ile açılıyor.
- Kendi indirme onay penceresi, aynı dosya uyarısı; indirme için açılan boş sekme kendiliğinden kapanıyor.
- Yayın (akış) indirirken kalite ve boyut seçimi; yanıt vermeyen indirmede uyarı; gizli indirmelerin adı bildirimde gizli; İndirilenler'de uzun basma menüsü ve iptal onayı.
- VPN sunucusuna ulaşılamayınca "Bağlı" yerine uyarı.
- Sayfada bul, sesli okuma, çeviri ve parola çubukları aynı yüzen çubukta; çeviride ilerleme ve "Orijinali göster".
- Adres çubuğu boşken öneriler; araç çubuğunda etkin profil; QR ekranında fener ve galeri.
- Sekmeler: klavye kendiliğinden açılıyor, yeni gruba kaydırılıyor, daha uzun "Geri al", menülerde simgeler.
- Görüntüleyicilerde durum çubuğu ve başlık renkleri düzeltildi, simgeler tek stile çevrildi, metinler "siz" diliyle.
