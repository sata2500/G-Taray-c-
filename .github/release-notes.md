Bu sürüm bir güvenlik denetiminin sonucudur: tarayıcıya kötü niyetli sayfalarla saldırdık, bulduğumuz açıkları kapattık.

## Kapatılan açıklar

- **Kötü bir sayfa uygulamayı bir daha açılmaz hale getirebiliyordu.** Başlığı aşırı uzun bir sayfa geçmişe yazılınca uygulama her açılışta çöküyordu. Artık sınır var; bu duruma düşmüş bir kurulum da güncelleyince kendiliğinden düzelir.
- Aşırı büyük bildirim ve aşırı büyük "paylaş" isteğiyle uygulama çökertilebiliyordu; ikisi de kapatıldı.
- Tam ekrana geçen site artık adıyla duyurulur. Tam ekranı kullanıp sahte banka sayfası göstermek zorlaşır.
- Yüklü web uygulamaları kendi sitelerinin dışına çıkınca adres çubuğu her zaman görünür.

## Yeni

- **Zararlı site listesi.** Google'ın listesine ek olarak Siber Güvenlik Başkanlığı (USOM), URLhaus, OpenPhish ve PhishTank kaynaklı 50 binden fazla adres denetlenir. Türkiye'deki sahte siteler de içindedir. Liste telefona iner; girdiğiniz adresler hiçbir yere gönderilmez.
- **Uygulama dosyası denetimi.** İndirilen APK açılmadan önce incelenir: bilinen bir uygulamanın adını taşıyan başka bir paket mi, başkasının imzasıyla mı gelmiş, ekranı yönetmek ya da SMS okumak istiyor mu? Sonuç kurulumdan önce yazar.
- **Kapalıyken de site bildirimleri.** İzin verdiğiniz sitelerin bildirimleri tarayıcı kapalıyken de gelir. Ayarlardan kapatılabilir.
- **Web uygulamalarında form doldurma.** Yüklü web uygulamalarının pencerelerinde de parola, adres ve kart seçilebilir.

## Düzeltme

- YouTube'da masaüstü görünümü kapatılınca sayfa mobile dönmüyordu. YouTube seçimi kendi çerezinde de saklıyormuş; artık o da geri çevriliyor.

## Bilinmesi gerekenler

- Kapalıyken gelen bildirimler, diğer Android uygulamalarındaki gibi Google'ın bildirim sunucusundan geçer. İçerik şifrelidir; Google yalnızca bir iletinin geldiğini görür. Google Play Hizmetleri olmayan telefonda çalışmaz.
- Dosya denetimi bir virüs programı değildir; bilinen tehlike işaretlerine bakar. "Belirgin bir tehlike bulunmadı" demek dosyanın güvenli olduğunu kanıtlamaz.
- Liste yalnızca bildirilmiş siteleri tanır; bugün açılmış bir sahte site listede olmayabilir.
