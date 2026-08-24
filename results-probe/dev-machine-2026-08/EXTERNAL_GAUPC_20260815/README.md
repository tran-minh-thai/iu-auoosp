# GAUPC, 2026-08-15 — bản lưu nén

Cây giải nén của lượt này đã chuyển vào kho mã: `iuno-results/GAUPC-20260815/`.
Ở đây chỉ giữ **tarball gốc** và mã băm của nó, vì tarball là bản **đúng từng
byte** do máy đo phát hành — bản trong kho đã mất ký tự xuống dòng CRLF ở 9 tệp
trước khi `.gitattributes` được thêm.

Tarball còn chứa hai thư mục `dry-run/` và `preflight/` **không** có trong kho:
chúng chạy trên một máy khác (laptop i7-1260P, không phải máy đo i5-14400F) và
đã được gỡ khỏi cây kết quả để không ai đọc nhầm thành một phần của chiến dịch.

Kiểm lại:

    shasum -a 256 -c iuno-results-GAUPC-20260815.tar.gz.sha256
