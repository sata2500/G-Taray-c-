# Reflex 2 planı (0.46.0 ve sonrası)

Amaç: korumayı güçlendirmek, kullanıcının istemediği bölümleri kendisinin kaldırabilmesi, isteğe bağlı Tor bağlantısı.

## Bugün olanlar

uBlock Origin (paketle gelir), izleyici engelleme (olağan/katı), izleme parametrelerini adresten silme, yalnız HTTPS,
Global Privacy Control, çerez pencerelerini reddetme, zararlı bağlantı uyarısı, güvenli DNS, gizli sekmelere özel VPN.

## Araştırmanın sonucu

| Konu | Bulgu | Karar |
|---|---|---|
| Özel filtre | uBlock'un öğe seçicisi Android'de çalışır ama küçük ekranda zordur; süzgeçleri kendi panosunda durur ([uBO wiki](https://github.com/uBlockOrigin/uBlock-issues/wiki/Element-picker)) | Kendi seçicimiz ve listemiz (yardımcı eklentide). uBlock ile aynı yazım biçiminin alt kümesi; ileri düzey için uBlock panosu bir dokunuş uzakta kalır |
| Parmak izi | Motorda hazır: `fingerprintingProtection`, `baselineFingerprintingProtection` ([Mozilla](https://wiki.mozilla.org/Fingerprinting)). Güçlü koruma bazı siteleri bozabilir | Üç düzeyli ayar; siteye özel kapatma |
| Yerel ağ | Motorda hazır: `lnaBlockingEnabled` (sitelerin evdeki yazıcı, modem gibi aygıtlara erişmesi) | Ayar olarak eklenir |
| E-posta izleyicileri | Motorda hazır, yalnız gizli sekme için | Açılır |
| Tor | `info.guardianproject:tor-android` 0.4.9.18.1, BSD lisanslı; arm64 kitaplığı sıkıştırılmış ~3 MB, 16 KB sayfalara uygun | Yapılabilir. 27 MB'lık ülke dosyaları pakete konmaz |
| Tor'un sınırı | Brave bile Tor penceresinin Tor Browser'ın yerini tutmadığını söyler ([tartışma](https://www.triplebit.org/blog/2025/02/26/in-defense-of-braves-private-window-with-tor/)) | Arayüz bunu açıkça yazar: IP gizlenir, tam anonimlik için Tor Browser |

## 1. aşama — Filtrelerim (0.46.0, yapıldı)

- **Öğe gizle:** menüden açılır. Dokunulan bölüm çerçevelenir; "Genişlet / Daralt" ile üst ya da alt öğe seçilir,
  "Önizle" ile gizlenir, "Kaydet" ile kalıcı olur. Seçici: önce kararlı `id`, sonra sınıf, en son sıra; rastgele
  üretilmiş adlar kullanılmaz. Kaydedince "Geri al" çıkar.
- **Filtre listesi:** Reflex sayfasında siteye göre gruplu; aç/kapat, sil, elle ekle, dışa/içe aktar.
- **Yazım:** `site##seçici` (gizle), `site#@#seçici` (istisna), `||alan^` (isteği engelle), `@@||alan^` (izin ver),
  `!` (açıklama). Desteklenmeyen satır sessizce yutulmaz, nedeni söylenir.
- **Çalışma:** gizleme, sayfa çizilmeden önce `document_start`'ta stil olarak eklenir; istek engelleme motorun kendi kural sistemiyle (declarativeNetRequest).
  Gizli sekmede kaydedilen filtre, siteyi ele vereceği için yalnız oturum boyunca tutulur; kalıcı kayıt ayrıca sorulur.
- **Yedek:** filtreler uygulama yedeğine girer.

## 2. aşama — Daha fazla koruma (0.46.0)

- Hazır düzeyler: **Dengeli · Güçlü · En üst**. Her düzeyin neyi değiştirdiği ve hangi siteleri bozabileceği yazılır.
- Parmak izi koruması, yerel ağ koruması, siteler arası yönlendiren (Referer) bilgisini kısaltma, paylaşılan
  bağlantıdan izleme parametrelerini silme yapıldı.
- Sonraya kaldı: kapatınca silme (motor "şu siteler hariç" silmeyi desteklemiyor; ayrı bir çözüm gerekiyor) ve site
  panelinde bütün korumaları o sitede gevşeten tek düğme.

## 3. aşama — Tor (0.47.0, isteğe bağlı) — yapıldı

- Yalnız gizli sekmelerde, varsayılan kapalı (`tor/`). Gizli ana sayfadaki anahtar ya da Reflex ayarları.
- **Doğrudan bağlanma yok:** Tor bağlanana kadar gizli sayfa bekletilir (`TorGate`). Motorun genel vekili ölü bir kapıdır;
  yardımcı eklenti yalnız normal sekmeleri doğrudan (ya da VPN'den) çıkarır, gizli sekmeleri Tor'un kapısına yollar.
  Eklenti ya da Tor durursa gizli istekler başarısız olur (`ProxyRouter`).
- Her site ayrı devre kullanır (SOCKS kullanıcı adıyla yalıtım). Menüde "Yeni Tor devresi".
- Tor yalnız açık gizli sekme ya da süren gizli indirme varken çalışır; indirmeler de aynı kapıdan gider.
- **Engelli ağlar:** Otomatik yol önce doğrudan, ilerlemezse Snowflake köprüsünü dener; kullanıcı kendi obfs4/WebTunnel
  köprülerini ekleyebilir (IPtProxy). VPN açıksa Tor onun içinden bağlanır, köprü kullanılmaz.
- Açık gizli sekmeler varken açıp kapatmak onay ister ve o sekmeleri kapatır; bir sayfa iki farklı adresten görünmez.
- Sınırı: IP gizlenir ama tarayıcı parmak izi Tor Browser'ınki gibi herkesle aynı değildir.

## Doğrulama

Birim: filtre çözümleme, seçici üretme, düzeylerin ayar karşılıkları. Emülatör (elle): öğe gizleme akışı, yeniden
açılışta gizli kalma, istek engelleme, siteye özel gevşetme; Tor için vekil kapalıyken istek çıkmadığı.
