/* Hata sayfası: metinler adresin sorgu kısmından gelir ve yalnızca düz metin olarak yazılır. */
const veri = new URLSearchParams(document.documentURI.split("?").slice(1).join("?"));
const al = (ad) => veri.get(ad) || "";
const oge = (id) => document.getElementById(id);
const goster = (id, metin) => {
  if (metin) {
    oge(id).textContent = metin;
    oge(id).classList.remove("gizli");
  }
};

// Uygulamanın o anki renkleri (telefonun duvar kâğıdı renkleri dahil).
["zemin", "yuzey", "yazi", "soluk", "vurgu", "vurgu-ustu", "ikincil", "ikincil-ustu"].forEach((ad, i) => {
  const renk = al("renkler").split(",")[i];
  if (/^[0-9a-f]{6}$/i.test(renk || "")) document.documentElement.style.setProperty("--" + ad, "#" + renk);
});

document.title = al("baslik");
goster("baslik", al("baslik"));
goster("adres", al("adres"));
goster("aciklama", al("aciklama"));
goster("not", al("not"));
goster("kod", al("kod"));
oge("simge-" + (al("simge") || "uyari")).classList.remove("gizli");

const httpIzni = al("yalnizhttps") === "1" && typeof document.reloadWithHttpsOnlyException === "function";
if (httpIzni) {
  // Yeniden denemek aynı sayfayı getirir; asıl seçenek şifresiz sürümle sürdürmek.
  oge("yeniden").classList.add("gizli");
} else {
  goster("yeniden", al("yeniden"));
}
oge("yeniden").addEventListener("click", () => location.reload());

// Sayfanın saklanmış kopyası varsa asıl düğme odur.
if (al("saklanan")) {
  goster("saklanan", al("saklananyazi"));
  oge("yeniden").classList.add("ikincil");
  oge("saklanan").addEventListener("click", () => {
    location.href = al("saklanan");
  });
}

if (httpIzni || al("httpadres")) {
  goster("http", al("http"));
  oge("http").addEventListener("click", () => {
    if (httpIzni) document.reloadWithHttpsOnlyException();
    else location.href = al("httpadres");
  });
}
if (al("geri") && history.length > 1) {
  goster("geri", al("geri"));
  oge("geri").addEventListener("click", () => history.back());
  if (al("devam")) {
    // Tehlikeli sitede ana düğme güvenli seçenektir; yeniden denemek aynı uyarıyı getirir.
    oge("yeniden").classList.add("gizli");
    oge("geri").classList.remove("ikincil");
  }
}
// Tehlikeli site: karar kullanıcının. Adres uygulamanın ürettiği tek kullanımlık bir anahtardır; siteler bunu üretemez.
if (al("devam")) {
  goster("ayrinti", al("ayrinti"));
  oge("panelYazi").textContent = al("panel");
  oge("kabul").textContent = al("kabul");
  oge("ayrinti").addEventListener("click", () => oge("panel").classList.toggle("gizli"));
  oge("kabul").addEventListener("click", () => {
    location.href = al("devam");
  });
}
// Geçersiz sertifika: yalnızca bu oturum için geçici izin (HSTS kullanan sitelerde motor izin vermez).
if (al("sertifika") === "1" && typeof document.addCertException === "function") {
  goster("ayrinti", al("ayrinti"));
  oge("panelYazi").textContent = al("panel");
  oge("kabul").textContent = al("kabul");
  oge("ayrinti").addEventListener("click", () => oge("panel").classList.toggle("gizli"));
  oge("kabul").addEventListener("click", async () => {
    try {
      await document.addCertException(true);
      location.reload();
    } catch (e) {
      console.error(e);
    }
  });
}
