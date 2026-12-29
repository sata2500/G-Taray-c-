# Cihaz köprüsü: araştırma ve plan

Amaç: Yapay zekâ asistanı (Claude) ve destekleyen siteler, telefon sahibinin izniyle, kablo ve bilgisayar olmadan
telefona hata ayıklama bağlantısı kursun; uygulama yüklesin, günlük ve ekran görüntüsü alsın, dokunup yazsın.

Durum: araştırma bitti, geliştirme başlamadı. Aşağıdakilerin hiçbiri henüz gerçek telefonda denenmedi.

## Sonuç

| Soru | Cevap |
| --- | --- |
| Uygulama kendi telefonunun hata ayıklama sistemine kablosuz bağlanabilir mi? | Evet, Android 11 ve üstünde. Shizuku ve LADB bunu yapıyor. |
| Buluttaki Claude telefona ulaşabilir mi? | Evet, aradaki küçük bir aktarma sunucusuyla. Önce 0. adımla kanıtlanacak. |
| Siteler doğrudan kullanabilir mi? | Kısmen. AI Studio WebUSB kullanıyor, Gecko'da WebUSB yok. Taklit katmanı yazılabilir; çalışacağı belirsiz. |

## Yapı

    Claude  →  aktarma sunucusu (kullanıcının Cloudflare hesabı)  ←  köprü uygulaması  →  telefonun adbd'si

- **Köprü ayrı bir uygulama olur** (VPN çekirdeği gibi, ayarlardan kurulur). Android bir uygulamayı güncellerken onu
  kapatır; köprü tarayıcının içinde olsaydı yeni sürüm yüklenirken bağlantı kopardı. Ayrıca bu geniş yetki tarayıcıya
  ve açtığı sitelere hiç girmez.
- **Telefon dışarıya bağlanır**, dışarıdan telefona kapı açılmaz. Aktarma: Durable Object + WebSocket.
- **Claude tarafı:** sunucu bir MCP sunucusudur ve claude.ai'ye özel bağlayıcı olarak eklenir. Bağlayıcı bulut
  oturumunda görünmezse yedek yol, oturumdan aynı sunucuya HTTPS isteğidir (alan adı izni + ortam gizli değeri).
- **ADB istemcisi:** libadb-android (GPL-3.0 / Apache-2.0) ya da aynı protokolün küçük bir uygulaması. Kütüphane
  güvenlik denetiminden geçmemiş; seçmeden önce kodu incelenecek.
- **Uygulama dosyası** bağlayıcıdan geçmez; köprü GitHub'dan indirir, SHA-256 ve imzasını denetleyip kurar.

Araçlar: durum, ekran görüntüsü, ekrandaki öğeler, dokunma/kaydırma/yazma/tuş, uygulama açma/kapatma, kurma, günlük,
işlemci ve bellek ölçümü. Serbest kabuk komutu ayrı bir izindir ve kapalı gelir.

## Güvenlik kuralları

1. Oturum yalnızca telefondan başlar, süresi vardır (varsayılan 30 dk) ve kalıcı bildirimdeki "Durdur" ile hemen biter.
2. Varsayılan kapsam yalnızca **deneme sürümüdür**: öndeki uygulama o değilse görüntü alınmaz, dokunulmaz.
   Tüm telefon ayrı bir izindir.
3. Kurma, veri silme ve serbest komut her seferinde telefonda onay ister.
4. Yapılan her iş telefonda listelenir.
5. Android 14, 15 ve 16'da güvenlik yaması 2026-05-01'den eskiyse köprü açılmaz (CVE-2026-0073: aynı ağdaki biri
   kablosuz hata ayıklamaya izinsiz girebiliyor).
6. Oturum bitince kablosuz hata ayıklama kapatılır; ortak Wi-Fi'de uyarı verilir.
7. Ekran görüntüleri aktarma sunucusundan ve Anthropic'ten geçer; sunucu bunları saklamaz. Uçtan uca şifreli değildir.
8. Ekranda görünen yazılar komut sayılmaz: bir sayfa asistana yön vermeye çalışabilir. 2. ve 3. kural bunun içindir.

## Riskler

- **Google telefonun kendine bağlanmasını kısıtlayabilir.** Temmuz 2026'da bir ADB geliştiricisi adbd'nin yalnızca
  Wi-Fi arayüzünü dinlemesini önerdi. Karar yok. Köprü 127.0.0.1 yanında telefonun Wi-Fi adresini de dener; bunun
  kısıtlamadan sonra da çalışacağı kesin değil.
- Android 17'de kablosuz hata ayıklama yenilendi (ADB Wi-Fi 2.0); kendine bağlanma için belgede bilgi yok.
- Bağlantı noktası her açılışta değişir; mDNS ile bulunur. Wi-Fi bağlantısı gerekir.
- Bazı üreticiler dokunma ve kurma için ek geliştirici ayarı ister.

## Adımlar

0. **Kanıt:** yalnızca "merhaba" diyen aktarma sunucusu; bağlayıcı bulut oturumunda görünüyor mu?
1. **Temel köprü:** eşleştirme, bağlanma, durum, ekran görüntüsü, günlük.
2. **Denetim:** dokunma, yazma, ekrandaki öğeler, kurma; canlı test adımlarının köprüye uyarlanması.
3. **Siteler:** tarayıcıda siteye özel izinle WebUSB taklidi; ilk deneme AI Studio.
   USB ve ağ üzerindeki ADB iletileri aynı biçimdedir; sayfa bir telefon görür, köprü iletileri adbd'ye taşır.
   Site tarayıcıyı ya da mobil ekranı reddederse bu adım çalışmaz.

## Kaynaklar

- AI Studio, telefona kurma: <https://ai.google.dev/gemini-api/docs/aistudio-android>
- Mozilla ve WebUSB: <https://theregister.com/2026/04/14/firefox_nightly_web_serial>
- libadb-android: <https://github.com/MuntashirAkon/libadb-android>
- ADB kısıtlama tartışması: <https://kitsumed.github.io/blog/posts/android-may-soon-restrict-on-device-adb/>
- CVE-2026-0073: <https://source.android.com/docs/security/bulletin/2026/2026-05-01>
- ADB Wi-Fi 2.0: <https://android-developers.googleblog.com/2026/09/wireless-debugging-adb-wifi-2.html>
- Özel bağlayıcı: <https://claude.com/docs/connectors/custom/add-unlisted>, sınırlar: <https://claude.com/docs/connectors/building/index>
- Bulut oturumunda bağlayıcılar: <https://code.claude.com/docs/en/cloud-environments>
