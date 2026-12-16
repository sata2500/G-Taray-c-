## G-Tarayıcı 0.33.0 — Görselli haber akışı

**Ana sayfadaki haberler**
- Haberler artık görselli kartlarla gelir: ilk haber büyük manşet, diğerleri büyük fotoğraflı. Her kartta kaynağın simgesi, adı, zamanı ve bir menü var (yeni sekmede aç, paylaş, kaynağı gizle).
- Mobil veride de görseller görünür. Veri tasarrufu açıkken küçük resim kullanılır; tasarrufta "görselleri engelle" açıksa görsel indirilmez. Akış ayarlarına "Haber görselleri" anahtarı eklendi.
- Görseller kart ekrana yaklaşınca iner ve telefonda saklanır, aynı görsel ikinci kez indirilmez. Beslemesinde görsel olmayan haberler için haber sayfasının yalnızca baş kısmı okunur.
- Görseli olmayan haber düzgün bir metin kartı olarak görünür; yüklenirken boş alan yerine kart iskeletleri çıkar.

**Diğer düzeltmeler**
- Yüzen adres çubuğunun arkası hafifçe koyulaşır, haber kartları çubukla iç içe görünmez.
- Site bilgisi, hiç açılmamış bir https adresinde (ör. doğrudan indirmeye giden bağlantı) artık "Güvenli değil" yerine "Denetlenmedi" der.
- GitHub sürüm dosyası gibi imzalı bağlantılardan indirirken dosya adı UUID yerine asıl addır (ör. G-Tarayici-0.33.0-arm64-v8a.apk).
