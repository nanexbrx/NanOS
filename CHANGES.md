# NanOS 0.8.0

- Remote iPhone jauh lebih lengkap: buka aplikasi dari daftarnya, ketik teks dari iPhone, geser volume, lagu yang sedang diputar beserta posisinya, touchpad, timer tidur, dan jalan pintas ke Kontrol, CCTV, Input, Cari, dan Pengaturan. Tahan OK membuka menu aplikasi di Home.
- Tombol remote bersuara dan bergetar; keduanya bisa dimatikan di Lainnya. Daftar aplikasinya mengikuti TV.
- Halaman remote bisa dipasang di layar utama iPhone. Ikonnya membuka Bluefy, karena iOS tidak memberi Bluetooth ke aplikasi web.
- Intro: gambar mengikuti jam suara, jadi keduanya selalu pas. Intro menunggu layar siap, dan diulang kalau tertutup layar lain saat TV menyala. Suara di awal lebih keras.
- Nama rekomendasi tidak lagi tertimpa baris lagu.

# NanOS 0.7.2

- Tidak ada lagi latar gradien. Aplikasi tanpa rekomendasi menampilkan logonya sendiri di warna polos. Berlaku untuk semua aplikasi, termasuk yang baru dipasang.
- Aplikasi baru langsung dicek: kalau menerbitkan rekomendasi ke Android TV, gambarnya disiapkan saat itu juga.
- Play Store dan Play Games menampilkan game TV dari halaman publik Google Play.
- Logo baru: huruf N yang garis miringnya sebuah remote.
- CCTV pindah ke paling kiri di bar atas, jadi tidak terbuka saat menuju Pengaturan.
- Intro saat TV menyala, sekitar 4 detik dengan suara 3D yang bergerak mengikuti gambarnya. Tombol apa saja melewatinya. Bisa dimatikan atau diputar ulang di Pengaturan > Umum.
- Huruf aplikasi kini benar-benar Google Sans Flex. Sebelumnya build dari Windows salah menulis nama berkasnya, jadi TV memakai huruf cadangan.

# NanOS 0.7.1

- CCTV tidak lagi minta pindai QR setelah beberapa hari. Situs Tuya melupakan login 60 jam setelah kunjungan terakhir; NanOS kini memperpanjangnya sendiri tiap 12 jam, juga saat aplikasi lain dibuka. Kalau TV mati total lebih dari 60 jam, QR tetap perlu dipindai lagi.
- Gambar rekomendasi langsung tampil tanpa gradien dulu. Gambar pertama tiap aplikasi disiapkan lebih awal dan disimpan di TV; gradien hanya untuk aplikasi tanpa rekomendasi.

# NanOS 0.7.0

- Baru: iPhone jadi remote lewat Bluetooth, tanpa Wi-Fi. Nyalakan di Pengaturan → Remote dan perangkat → Remote iPhone, lalu masukkan kode sambung sekali di iPhone.
- iOS tidak mengizinkan iPhone menyamar sebagai remote Bluetooth biasa, jadi halaman remote (`remote-iphone/index.html`) dibuka di browser yang mendukung Web Bluetooth, misalnya Bluefy.
- Tombol: arah, OK, kembali, Home, volume, bisukan, putar/jeda, lagu sebelum/berikutnya, daya. Belum ada ketik teks dan tahan OK.

# NanOS 0.6.0

- Baru: saat tidak ada lagu, latar mengikuti aplikasi yang disorot. Kalau aplikasinya menerbitkan rekomendasi ke Android TV, gambar dan judulnya tampil bergantian.
- Netflix menampilkan Top 10 di Indonesia dari halaman publik Netflix. TCL Channel dan BrowseHere menampilkan film populer dari BrowseHere.
- Tanpa lagu yang diputar, gambar latar tidak pernah diburamkan. "Ketajaman poster" hanya berlaku untuk poster lagu.
- Saat lagu dijeda, poster dan lirik memberi tempat ke latar aplikasi yang disorot. Kartu kecil lagunya tetap ada.
- Lagu yang aplikasinya sudah ditutup tetap bisa dilanjutkan dari kartu kecilnya, tetapi poster dan liriknya tidak lagi memenuhi layar.
- Now playing juga mengenali lagu Spotify yang diputar di perangkat lain (Spotify Connect).
- CCTV lebih cepat: satu sambungan ke server untuk semua kamera, dan gambar terakhir tampil sambil menunggu.
- Pengaturan → Latar belakang: "Ikuti aplikasi saat tidak ada lagu" dan "Rekomendasi aplikasi".
- Halaman pengaturan dipisah ke `SettingsPages`.

# NanOS 0.5.1 (uji coba)

- Baru: CCTV di bar atas, di samping Home, kontrol cepat, dan Pengaturan. Kamera tampil langsung di layar Home. Menampilkan kamera Bardi dari semua rumah lewat cloud Tuya, tanpa harus satu Wi-Fi.
- Pertama kali, pindai kode QR di TV dengan aplikasi Bardi. NanOS tidak meminta atau menyimpan sandi; sesi login tersimpan di TV sampai dikeluarkan.
- Atas/bawah memilih kamera, OK layar penuh, kiri/kanan pindah kamera saat layar penuh. Tanpa suara.
- Belum mendukung kamera Xiaomi.

# NanOS 0.4.0

- Nama baru, tampilan baru: Home, Apps, kontrol cepat, dan Pengaturan.
- Poster lagu dan lirik live kini memenuhi layar Home.
- Dock dan Apps memakai satu urutan. Pindahkan dengan tahan OK; OK menyimpan, Back membatalkan.
- Baru: timer tidur, matikan TV, jangan ganggu, sembunyikan aplikasi, ukuran lirik, ketajaman dan kegelapan poster.
- Lirik dipilih dari versi yang durasinya paling dekat dengan lagu.
- Dihapus dari Home: cuaca, YouTube Discover, lagu terakhir diputar, serta ping dan kecepatan Wi-Fi.
