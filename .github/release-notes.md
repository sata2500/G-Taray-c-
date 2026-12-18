## G-Tarayıcı 0.34.0 — Oynatıcıdan kayıt, PiP düzeltmeleri, motor güncellemesi

**Yeni: Oynatıcıdan kaydet**
- İndirme panelinde "Oynatıcıdan kaydet" kartı: sitenin kendi oynatıcısının çözüp parça parça yüklediği video ve ses verisi doğrudan yakalanıp tek dosyada birleştiriliyor. Bağlantı çözmeye çalışan klasik indirme başarısız olduğunda bu yöntem çalışır.
- Başlatınca sayfa bir kez yenilenir; video sessiz ve hızlandırılmış oynatılır, bitince dosya İndirilenler'e (gizli sekmede şifreli kasaya) kaydedilir. İstediğiniz an "Durdur" ile o ana kadarki bölüm kaydedilir.
- Reklam parçaları ayıklanır; disk dolmak üzereyse kayıt kendiliğinden durur.
- DRM ile korunan videolar (ücretli yayın platformları) kaydedilemez; bu durumda açık bir uyarı gösterilir.

**Resim içinde resim (PiP)**
- Pencerenin bazen boş/saydam görünmesi giderildi: video hazır olana kadar siyah zemin gösteriliyor ve oynatıcıya bağlanma birkaç kez yeniden deneniyor.
- Shorts'ta kaydırınca pencere boyutu artık kaybolmuyor; yatay video dikey pencereye kırpılmıyor.

**Güncellemeler ve güvenlik**
- Tarayıcı motoru (GeckoView / Android Components) 162.0.1 sürümüne güncellendi; derleme araçları, Compose, AndroidX ve biyometrik kütüphaneler güncellendi.
- Tüm bağımlılıklar bilinen güvenlik açıklarına karşı tarandı; Guava'daki açık (GHSA-xxph-c9ww-hj94) yamalı sürüme yükseltilerek kapatıldı.
- Kaynak kodda görünmez yön/BOM karakterleri temizlendi.
