# Cihaz köprüsü

Bir yapay zekâ aracı ya da geliştirici, telefonunuzda uygulama kurup deneyebilir; günlüğünü ve ekranını görebilir.
Bilgisayar ve kablo gerekmez. Telefon tarafı G-Tarayıcı'nın içindedir (Ayarlar → Cihaz köprüsü), bu klasörde iki ucu
buluşturan sunucu ile aracın çalıştırdığı program vardır.

    araç (kopru.mjs + adb)  →  buluşma noktası (sizin Cloudflare hesabınız)  ←  G-Tarayıcı  →  telefonun hata ayıklama hizmeti

## 1. Buluşma noktasını kurmak (bir kez)

Cloudflare'in ücretsiz planı yeterlidir. Hepsi telefondan yapılabilir; birini seçin:

- **Düğmeyle:** [Cloudflare'e kur](https://deploy.workers.cloudflare.com/?url=https://github.com/sata2500/G-Taray-c-/tree/main/tools/device-bridge).
  Cloudflare ve GitHub hesabınızla girin, **Build command** kutusuna `npm run hazirla` yazın, **Deploy**'a dokunun.
- **GitHub Actions ile (bu deponun kopyasında):** Cloudflare'de "Edit Cloudflare Workers" şablonuyla bir API anahtarı
  oluşturun, depoda `CLOUDFLARE_API_TOKEN` ve `CLOUDFLARE_ACCOUNT_ID` gizli değerlerini tanımlayın, "Köprü sunucusunu
  yayınla" iş akışını çalıştırın.
- **Komutla:** `npm install && npm run deploy`

Çıkan `https://….workers.dev` adresini Ayarlar → Cihaz köprüsü → Sunucu adresi'ne yazın.

## 2. Telefonu eşlemek (bir kez)

Android 12 ya da yenisi gerekir; bu adımda Wi‑Fi de gerekir (aşağıda Wi‑Fi'siz yol var). Android 14-16'da güvenlik yaması Mayıs 2026 ya da daha yeni olmalıdır.

1. Geliştirici seçenekleri'ni açın (Derleme numarası'na yedi kez dokunun).
2. Ayarlar → Cihaz köprüsü → "Eşlemeyi başlat"a dokunun.
3. Geliştirici seçenekleri → Kablosuz hata ayıklama → "Eşleme koduyla cihaz eşle"ye dokunun.
4. Altı haneli kodu, pencereyi kapatmadan bildirimdeki "Kodu yaz"a yazın.

### Wi‑Fi yoksa

Telefon ile araç arasındaki bağlantı mobil veriyle çalışır; Wi‑Fi'yi yalnızca Android'in "Kablosuz hata ayıklama" düğmesi
ister. İki yol var, ikisi de telefon yeniden başlayana dek yeter:

- Başka bir telefonun erişim noktasına kısa süreliğine bağlanın, yukarıdaki gibi eşleyin, "Yalnızca mobil veriyle çalış"ı
  açıp ilk bağlantıyı oluşturun. Sonra Wi‑Fi'yi kapatabilirsiniz.
- Telefonda USB hata ayıklamayı açıp bilgisayara bağlayın, `adb tcpip 5555` verin, kabloyu çıkarın; Ayarlar → Cihaz köprüsü →
  "Komutu verdim, bağlan"a dokunup telefondaki pencerede izin verin.

Bu sırada telefonun 5555 numaralı bağlantı noktası ağa açıktır. Tanınmayan bir cihaz bağlanmak isterse telefon size sorar;
siz istemediyseniz izin vermeyin. "Yalnızca mobil veriyle çalış"ı kapatmak onu da kapatır.

## 3. Bağlanmak (her oturumda)

1. "Bağlantı oluştur"a dokunun, bağlantıyı araca verin (ör. sohbete yapıştırın).
2. Araç bağlanınca telefonda çıkan kodun araçtakiyle aynı olduğunu görüp "İzin ver"e dokunun.

Araç tarafında Node 22+ ve `adb` gerekir:

    curl -sO https://SUNUCU/kopru.mjs && curl -sO https://SUNUCU/kanal.mjs
    node kopru.mjs 'https://SUNUCU/k#…'      # açık kalmalı
    adb connect 127.0.0.1:5599

Bundan sonra `adb install`, `adb logcat`, `adb exec-out screencap -p` gibi komutlar telefonda çalışır. Kapsam dışındaki
komutlar 126 koduyla ve nedeniyle döner. Bağlantı adresini bir tarayıcıda açan da aynı yönergeyi görür.

Telefonda "Ayrı ekranda çalıştır" açıksa uygulama kullanıcının görmediği ikinci bir ekranda çalışır. Tek komutluk `input`,
`am start`, `exec-out screencap -p` ve `exec-out uiautomator dump /dev/tty` oraya gider. Birleşik komutta (`a; b`) ekran
numarasını siz yazın (`input -d NO`, `am start --display NO`); numara bağlanınca yazılır. Klavye açılmaz, `input text`
çalışır. Bağlantı yenilenirse ekran da yenilenir: uygulamayı `am force-stop` ile kapatıp yeniden açın.

## İzinler

| Kapsam | Araç ne yapabilir |
| --- | --- |
| Deneme sürümü (varsayılan) | Yalnızca `com.gtarayici.browser.debug` |
| Bu oturumda kurulanlar | Kendi kurduğu, telefonda önceden olmayan uygulamalar ve elle eklenen paketler |
| Tüm telefon | Süzgeç yok; ekran kilidi ya da uygulama parolası ister |

Dar kapsamda komutlar ayrıştırılıp yeniden yazılır; ekranda izinli uygulama yoksa ekran görüntüsü alınmaz ve dokunulmaz.
İki sınır akılda tutulmalı: denenen uygulama kendi içinden telefonun olağan izinleriyle her şeyi yapabilir ve `am start`
gibi komutlar ona istediği veriyi verebilir. Araca güvenmiyorsanız bağlantı vermeyin.

## Güvenlik

- Bağlantı her seferinde yeniden üretilir, tek araç kullanabilir, yarım saat içinde kullanılmazsa geçersiz olur.
- Telefon ile araç arasındaki veri uçtan uca şifrelidir (ECDH P-256, HKDF-SHA256, AES-256-GCM). Gizli bölüm adresin `#`
  sonrasındadır ve sunucuya gitmez; sunucu yalnızca şifreli veriyi, boyutunu ve zamanını görür.
- Bağlantıyı ele geçiren biri sizden önce katılabilir. Bu yüzden kodu karşılaştırmadan izin vermeyin.
- Eşleme sonrası tarayıcı kendine `WRITE_SECURE_SETTINGS` iznini alır; yalnızca kablosuz hata ayıklamayı açıp kapatmak
  için kullanır. Geri almak için: `adb shell pm revoke com.gtarayici.browser android.permission.WRITE_SECURE_SETTINGS`
- Aracın gördüğü ekran görüntüleri ve günlükler o aracın hizmetine gider.

## Denetim

    npm install && npm test          # sunucu + gerçek adb + sahte telefon
    npm run hazirla && KAPSAM=DEBUG_APP node test-telefon.mjs    # tarayıcının Kotlin kodu ile (KAPSAM=WHOLE_PHONE da var)
