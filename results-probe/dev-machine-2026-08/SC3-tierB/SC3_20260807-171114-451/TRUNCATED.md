# Hiện vật này RỖNG — `raw_results.csv` 0 byte

`run_meta.json` đầy đủ, nhưng file kết quả không có dòng nào. **Không biết lần
chạy này từng chứa gì**, nên không con số nào được rút ra từ đây.

Nguyên nhân đã phân định (2026-08-08): thư mục dự án nằm trong
`<home>/My Drive/`, tức Google Drive. Chạy đúng cùng một lệnh, cùng mã,
ghi ra đĩa cục bộ cho 9.453 byte / 12 dòng, ghi vào thư mục Drive cho 0 byte.
`ResultWriter` gọi `flush()` sau **mỗi** dòng và `close()` chạy bình thường, nên
đây không phải lỗi Java.

Cổng G2 **không** dựa vào thư mục này. Kết luận đã công bố (Jaccard 0,25–0,43,
tau 0,08–0,43) nằm ở `SC3_20260807-171710-156` cùng bốn lần chạy phá vỡ hoà,
tất cả đều còn nguyên dữ liệu.

Ghi chú này tồn tại vì một thư mục có `run_meta.json` mà không có dòng nào sẽ bị
đọc thành một lần chạy đã đo và cho kết quả nhạt nhẽo.
