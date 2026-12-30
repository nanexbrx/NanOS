# NanOS

Launcher Android TV: poster lagu yang sedang diputar memenuhi layar dengan lirik live, dan sisanya mengikuti alur tvOS.

- **Home:** poster lagu, lirik tersinkron, tombol musik, dan Dock kaca berisi enam aplikasi.
- **Latar tanpa lagu:** gambar rekomendasi dari aplikasi yang disorot, atau logo aplikasinya di warna polos kalau tidak ada.
- **Apps:** tekan bawah dari Dock. Tahan OK (atau tekan MENU) pada aplikasi untuk memindahkan atau menyembunyikannya.
  Enam aplikasi pertama adalah isi Dock.
- **Kontrol cepat:** pilih jam di kanan atas. Isinya daya, Wi-Fi, jangan ganggu, audio, timer tidur, input, dan pencarian.
- **CCTV:** ikon kamera di bar atas; kamera tampil langsung di layar Home. Kamera Bardi dari semua rumah lewat cloud Tuya; masuk sekali dengan memindai kode QR.
- **Pengaturan:** ikon gear di Dock.
- **Remote iPhone:** lewat Bluetooth, dari https://nanexbrx.github.io/nanos-remote/ (berkasnya di `remote-iphone/`) di Bluefy. Isinya tombol dan touchpad, daftar aplikasi, ketik teks, lagu dan volume, timer tidur, dan jalan pintas. Mati sampai dinyalakan di Pengaturan.

## Build dan pasang

```powershell
.\build.ps1            # hanya membuat build\NanOS-0.8.0.apk
.\build.ps1 -Install   # sekaligus memasang ke TV yang tersambung lewat ADB
```

APK terbaru juga dibangun oleh GitHub Actions di setiap push ke `main` dan ada di halaman **Releases**.

Pemasangan pertama di TV baru: `./install.sh <ip-tv>` juga memberi izin yang diperlukan. ID paket tetap
`com.rampey.materialtv`, jadi NanOS memperbarui GlassTV yang sudah terpasang beserta izin dan isi Dock-nya.

## Izin

- Akses notifikasi: membaca lagu yang diputar dan mengatur Jangan ganggu. Isi notifikasi tidak dibaca.
- Aksesibilitas: tombol Home, mematikan layar, dan timer tidur. Isi layar tidak dibaca.
- Bluetooth: hanya untuk remote iPhone. HP harus memasukkan kode dari TV sekali; sesudah itu memakai kunci yang tersimpan. Sambungannya tidak dienkripsi, jadi jangan mengetik rahasia dari remote; kolom kata sandi ditolak. Yang dikirim ke iPhone: daftar aplikasi beserta gambarnya, lagu yang diputar, volume, dan timer tidur. Mengetik memakai metode masukan aksesibilitas Android, yang tidak membaca isi layar.
- Penggunaan aplikasi: hanya untuk urutan awal aplikasi.
- Acara TV (opsional): membaca rekomendasi yang diterbitkan aplikasi ke Android TV. Gambarnya diunduh dari tautan aplikasi itu. Netflix tidak menerbitkannya, jadi NanOS membaca halaman publik Top 10 Netflix (`netflix.com/tudum/top10`) saat Netflix terpasang, dan halaman publik game TV Google Play untuk Play Store dan Play Games. Gambar pertama tiap aplikasi diambil lebih awal dan disimpan di TV.
- Internet: judul, artis, dan durasi lagu dikirim ke LRCLIB, lalu LiriQo, untuk mencari lirik. Gambar album diunduh hanya jika
  pemutar memberi tautannya.
- CCTV: saat dibuka, tersambung ke situs kamera Tuya (`ismartlife.me`) dan kamera. Sesi login tersimpan di TV dan diperpanjang dengan kunjungan singkat tiap 12 jam.

## Lisensi

Apache 2.0, lihat [LICENSE](LICENSE). Berdasarkan [Material TV Launcher](https://github.com/0xRampey/material-tv-launcher). Kode dan sumber dayanya sudah banyak diubah dari aslinya.
Menyertakan material-color-utilities (Apache 2.0) dan Google Sans Flex (SIL OFL 1.1). Tata letaknya terinspirasi
[altvOS](https://github.com/glukhsergey/altvOS); tidak ada kode atau gambar altvOS di sini.
