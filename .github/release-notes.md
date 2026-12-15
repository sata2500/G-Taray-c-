## G-Tarayıcı 0.29.1 — Hata ve güvenlik düzeltmeleri

- Sitelerin açtığı yeni pencereler (giriş pencereleri, "yeni sekmede aç") artık yeni bir sekmede açılıyor.
- Başka uygulamalardan gelen bağlantılar yalnızca web adresiyse (http/https) açılıyor.
- Duraklatılan indirmeler gerçekten duruyor ve kaldığı yerden sürüyor.
- Kasa: dizin dosyası bozulursa yedeğinden açılıyor; dosya kaybına yol açabilen durumlar giderildi.
- VPN bildirim hizmeti bazı durumlarda uygulamanın kapanmasına yol açmıyor.
- Uygulama kilidi: hatalı denemeler uygulama kapansa da sayılıyor, bekleme süresi her turda artıyor. Kilit artık yalnızca güçlü biyometriyle (ör. parmak izi) açılıyor; bazı yüz tanıma yöntemleri çalışmayabilir.
- Parolasız yedeklere VPN sunucu bilgileri yazılmıyor; VPN sunucu listesi cihazda şifreli saklanıyor.
- Gizli sekmeden başlatılan YouTube indirmeleri kalıcı listeye kaydedilmiyor.
- Ayrı profillerdeki sekmelerden yapılan indirmeler ana profilin çerezlerini göndermiyor.
- Ekran görüntüsü engeli gizli sekmelerde, kasada ve parolalarda tutarlı çalışıyor.
- Dosya adlarındaki görünmez ve yazı yönünü değiştiren karakterler temizleniyor.
- Yeni oluşturulan profil hemen seçilebiliyor.
- İlk açılışta beklenmedik "uBlock Origin eklensin mi?" penceresinin çıkması düzeltildi.
