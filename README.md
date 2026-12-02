# JefzManager

Cara build & release (sekali setup):
1. Upload isi folder ini ke repo GitHub (uploader biasa).
2. Di GitHub: buat file `.github/workflows/build.yml` lewat web (Add file -> Create new file), isi dari `WORKFLOW_build.yml`.
3. Settings -> Actions -> General -> Workflow permissions -> **Read and write permissions** -> Save.
4. Tiap push (atau Actions -> Run workflow) -> APK muncul di Releases (tag v1.0.<nomor>) dan di Artifacts.

Update tanpa uninstall: `app/jefz.jks` (keystore tetap) + versionCode naik otomatis per build. JANGAN hapus/ganti jefz.jks.
