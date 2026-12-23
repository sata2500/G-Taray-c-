## İndirmeler artık bir bağlantı yüzünden yavaşlamıyor

- **Yayın videoları (HLS/DASH):** Tek bir parça yavaşladığında veya koptuğunda diğer bağlantılar artık onu beklemiyor, sıradaki parçalarla devam ediyor.
- **Büyük parçalı yayınlar:** Az sayıda büyük parçadan oluşan yayınlarda da bütün bağlantılar kullanılıyor.
- **Kopan parça baştan inmiyor:** Sunucu destekliyorsa kaldığı bayttan sürüyor ve hemen yeniden bağlanıyor.
- **Takılan bağlantı yenileniyor:** Yanıt vermeyen veya diğerlerinden çok yavaş kalan bağlantı, 30 saniye beklenmeden değiştiriliyor.
- **Sunucu sınırına uyum:** Sunucu bu kadar bağlantıya izin vermiyorsa indirme durmuyor, daha az bağlantıyla sürüyor ve bir süre sonra yeniden artırmayı deniyor.
- **Süresi dolan adres:** Dosya inerken geçici adresin süresi dolarsa yenisi alınıp kaldığı yerden devam ediliyor.
- **Doğru hız göstergesi:** Yayın indirmelerinde hız artık parça bitince değil, veri geldikçe güncelleniyor.
- **Tanılama kaydı:** Her indirmenin ortalama hızı ve kaç bağlantının koptuğu yazılıyor. Site adresi ve dosya adı kaydedilmiyor.
