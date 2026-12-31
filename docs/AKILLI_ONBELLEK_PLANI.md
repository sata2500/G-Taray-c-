# Akıllı önbellek ve saklanan sayfalar (0.55.0)

## Amaç

Daha önce açılan bir sitenin değişmeyen parçaları telefondan gelsin; yalnızca yeni ya da değişen kısım indirilsin. Ayrıca bir sayfa, istenince olduğu gibi (resimleri ve düzeniyle) saklanıp internetsiz açılabilsin.

## Seçilen yol

Gecko'nun kendi HTTP önbelleği kullanılır; üstüne ikinci bir depo kurulmaz. Yardımcı eklentideki durağan kural kümesi (`cache-rules.json`, declarativeNetRequest) yanıtların `Cache-Control` başlığına ekleme yapar. Kuralları motor uygular, istekler eklentiyi beklemez.

| Dosya | Kural |
|---|---|
| Adında içerik özeti olan stil, betik, resim, yazı tipi (`app.3f9a1c2b.js`) | 1 yıl, `immutable`: yeniden sorulmaz |
| `?v=`, `?ver=`, `?hash=` taşıyan stil ve betik | 30 gün arkada tazeleme |
| Resimler | 7 gün arkada tazeleme |
| Yazı tipleri | 30 gün arkada tazeleme |
| Öteki stil ve betikler | 1 gün arkada tazeleme |
| Sayfanın kendisi, veri istekleri | dokunulmaz, her zaman ağdan |
| Doğrulama resimleri (captcha, QR) | dokunulmaz |

"Arkada tazeleme" (`stale-while-revalidate`): eldeki kopya hemen gösterilir, yenisi arkada istenir, bir sonraki açılışta kullanılır. Sitenin `no-store`, `no-cache`, `must-revalidate` isteği geçerli kalır; hata yanıtları uzun süre saklanmaz.

## Vazgeçilen yollar

- **Araya giren vekil sunucu:** HTTPS'i açmak gerekir; güvenliği düşürür.
- **Sayfanın eskisini gösterip sonra değiştirmek:** haber ve oturumlu sayfalarda yanlış bilgi gösterir.
- **Stil ve betiklere uzun süre:** eski betik yeni sayfayla çalışıp siteyi bozabilir; 1 günde tutuldu.
- **Sıkıştırma sözlükleri (RFC 9842):** en büyük kazanç burada, ama sitelerin desteklemesi gerekir; motor destekledikçe kendiliğinden gelir.

## Ölçüm

- Sekiz gerçek site, 555 durağan dosya (hesapla): 1 saat sonra ağı bekleyen istek 78 → 62, 1 gün sonra 108 → 63; indirilen 3,8 MB → 2,3 MB. Büyük sitelerin çoğu kendi önbelleğini zaten iyi kullanır; kazanç en çok ayarsız sitelerde ve yavaş bağlantıda görülür.
- Gerçek telefonda, her dosyası 0,4 sn geciken sınama sayfası (ikinci ve sonraki açılışlar): açık 0,54–0,93 sn, kapalı 1,0–2,7 sn. Yapay bir sayfadır; olağan sitelerde fark daha küçüktür.

## Saklanan sayfalar

`saver.js` yalnızca istenince sayfaya girer; belgeyi, kullanılan stilleri, resimleri ve yazı tiplerini tek HTML dosyasında toplar. Betikler, parola alanları ve gizli alanlar atılır; dosyadaki güvenlik ilkesi internete çıkmayı ve betiği yasaklar. Resimler sayfanın önbelleğinden okunur, çoğu yeniden indirilmez. Dosyalar uygulamanın kendi klasöründedir.

Mozilla Android Components `file://` adreslerini `loadUrl` içinde durdurduğundan saklanan sayfa, rastgele kimlikli bir iç adresle açılır ve dosya motora doğrudan verilir (`LocalPages`).

Bilinen sınırlar: henüz yüklenmemiş (aşağıda kalan) resimler saklarken indirilir; video ve etkileşimli haritalar saklanmaz.

## Kaynaklar

- https://web.dev/articles/stale-while-revalidate
- https://www.rfc-editor.org/rfc/rfc9842
- https://developer.mozilla.org/en-US/docs/Web/HTTP/Guides/Compression_dictionary_transport
- https://simonhearne.com/2020/network-faster-than-cache/
- https://bugzilla.mozilla.org/show_bug.cgi?id=1969396
- https://bugzilla.mozilla.org/show_bug.cgi?id=2002034
- https://github.com/mozilla-firefox/firefox (FIREFOX_162_0_2_RELEASE)
