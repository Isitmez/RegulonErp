# Birlikte geliştirme

Kurulum ve çalıştırma adımları [README](README.md) içindedir. Java 21 ve Maven
3.9+ kullanın. Her geliştirici kendi yerel veritabanını ve kullanıcı hesabını
oluşturur; gerçek çalışma verilerini Git'e eklemeyin.

1. Değişikliğiniz için ayrı bir dal açın: `git switch -c feature/kisa-aciklama`.
2. İlgili kodu değiştirin ve README'deki backend/masaüstü derleme komutlarını çalıştırın.
3. Değişen dosyaları `git diff` ve `git status` ile inceleyin.
4. Küçük ve açıklayıcı commit'lerle bir pull request açın. Beklenen davranışı ve yaptığınız kontrolleri belirtin.

Backend servisleri işlemleri yönetir; repository'ler çağıranın bağlantısını
kapatmaz veya commit etmez. Domain sınıflarına JavaFX/JDBC bağımlılığı eklemeyin.
Uygulanmış migration dosyalarını değiştirmeyin. Testler geçici SQLite dosyaları
kullanmalıdır. Ayrıntılı sınırlar [mimari dokümanında](docs/architecture.md) ve
[AGENTS.md](AGENTS.md) içindedir.

Migration dosyaları ham içerikleriyle doğrulandığı için `.gitattributes`, bu
SQL dosyalarında satır sonu dönüşümünü kapatır. Bu kuralı koruyun.

Ürün fotoğrafları yerel yan dosyalardır; mevcut veritabanı yedeğine dahil
değildir. Paylaşılacak örnek ekranlarda yalnızca temsili veri kullanın.

## İlk GitHub paylaşımı

Yerel depo `main` dalıyla hazırdır. GitHub'da boş bir depo oluşturun; aşağıdaki
adresteki kullanıcı ve depo adını kendi adresinizle değiştirin. GitHub'da ilk
oluşturma sırasında ek dosya oluşturmayın. README ve `.gitignore` projede
hazırdır; lisans seçimi ayrıca yapılabilir.

```powershell
git status
git add .
git diff --cached --stat
git commit -m "Prepare REGULON backend and desktop for collaboration"
git remote add origin https://github.com/KULLANICI/DEPO.git
git push -u origin main
```

Commit öncesindeki dosya listesini inceleyin. GitHub kimlik doğrulamasını Git'in
tarayıcı/credential manager akışı üzerinden tamamlayın; erişim belirtecini dosyaya
veya remote adresine yazmayın. Özel depo seçerseniz arkadaşlarınızı GitHub depo
ayarlarından collaborator olarak davet edin.
