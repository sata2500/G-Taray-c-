# Cihazlar arası eşitleme sunucusu — kurulum

G-Tarayıcı'nın yer imlerini, kayıtlı parolalarını, adres, kart ve geçiş anahtarlarını, profillerini ve (isterseniz) geçmişini cihazlarınız arasında
eşitleyen küçük sunucu. Sizin Cloudflare hesabınızda çalışır; Cloudflare'in ücretsiz planı yeter.

**Gizlilik:** Her şey telefonda, eşitleme anahtarınızla şifrelenir ve sunucuya şifreli gider. Sunucu adresleri,
sayfa başlıklarını, kullanıcı adlarını veya parolaları göremez; kayıtların kimlikleri bile anahtarlı özettir.
Eşitleme anahtarı sunucuya hiç gönderilmez.

Bir kez kurulur. Telefondan, tarayıcıyla yaklaşık 10 dakika sürer.

## 1. Veritabanını oluşturun

1. <https://dash.cloudflare.com> adresinde oturum açın.
2. Sol menü → **Storage & Databases** → **D1 SQL Database** → **Create** → ad: `gtarayici-sync` → **Create**.
   Tablo oluşturmanıza gerek yok; sunucu ilk istekte kendisi oluşturur.

## 2. Sunucuyu oluşturun

1. Sol menü → **Workers & Pages** → **Create** → **Create Worker** (Hello World şablonu) → ad: `gtarayici-sync` →
   **Deploy**.
2. **Edit code**'a basın. Düzenleyicideki her şeyi silin, bu klasördeki `worker.js` dosyasının **tamamını**
   yapıştırın ve **Deploy**'a basın.
3. Worker sayfası → **Settings** → **Bindings** → **Add** → **D1 database** → Variable name: `DB`,
   D1 database: `gtarayici-sync` → **Deploy**.

## 3. Deneyin

Worker sayfasının üstündeki adresi açın (ör. `https://gtarayici-sync.KULLANICI.workers.dev`). Şunu görmelisiniz:
`{"ok":true,"service":"gtarayici-sync"}`

## 4. Uygulamada açın

İlk telefonda: **Ayarlar → Genel → Cihazlar arası eşitleme → Eşitlemeyi kur → Yeni eşitleme başlat**. Sunucu
adresini yapıştırın. Uygulama bir **eşitleme anahtarı** ve bir QR kod gösterir; anahtarı güvenli bir yere yazın.

Diğer cihazlarda: **Eşitlemeyi kur → Bu cihazı bağla** → ilk telefondaki QR kodu okutun (ya da adresi ve anahtarı
elle yazın).

Anahtarı kaybederseniz verilere kimse ulaşamaz, siz de dahil; yeni bir eşitleme başlatmanız gerekir. Cihazlardaki
veriler kaybolmaz.

## İsteğe bağlı: adresi uygulamaya önceden yazdırmak

GitHub → depo → **Settings** → **Secrets and variables** → **Actions** → **Variables** → **New repository variable**:
`GT_SYNC_URL` = sunucu adresi (sonunda `/` olmadan). Sonraki sürümlerde adres kutusu dolu gelir.

## İsteğe bağlı: GitHub'dan yayınlamak

`worker.js` değiştiğinde kodu yeniden yapıştırmak yerine **Actions → Eşitleme sunucusunu yayınla → Run workflow**
kullanılabilir. Bunun için depoya iki gizli değer eklenmelidir (**Settings → Secrets and variables → Actions →
Secrets**):

| Ad | Değer |
|---|---|
| `CLOUDFLARE_API_TOKEN` | Cloudflare → sağ üst profil → **My Profile → API Tokens → Create Token → Edit Cloudflare Workers** şablonu; **Account Resources** altında hesabınızı seçin, ayrıca **Account → D1 → Edit** izni ekleyin |
| `CLOUDFLARE_ACCOUNT_ID` | Cloudflare ana sayfasında, sağdaki **Account ID** |

İş akışı veritabanı yoksa oluşturur ve sunucuyu yayınlar; adresi çalışma özetine yazar.

## Sınırlar

- Bir sunucuda en fazla 3 eşitleme hesabı açılabilir (`wrangler.toml` içindeki `MAX_ACCOUNTS`). Başkası adresinizi
  bulsa bile kotanızı dolduramaz.
- Tek kayıt en fazla 64 KB, tek gönderimde en fazla 500 kayıt.
- Ücretsiz D1: 5 GB alan, günde 100.000 yazım. Birkaç cihaz için fazlasıyla yeter.

## Deneme

`node test.mjs` (Node 22 veya üstü) sunucunun bütün denetimlerini yerel bir SQLite veritabanıyla çalıştırır.
