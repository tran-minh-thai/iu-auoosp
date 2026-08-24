# SC3 tầng B — ba lượt đầu là hiện vật RỖNG

`SC3_20260807-170947-068`, `SC3_20260807-171031-003`, `SC3_20260807-171114-451`
có `raw_results.csv` **0 byte**. Nguyên nhân đã xác định 2026-08-11: kho nằm trên
mount Google Drive, đôi khi nhận ghi rồi đọc lại ra rỗng. `ResultWriter` nay chặn
ca này bằng ngoại lệ, nhưng ba lượt trên chạy **trước** khi có chốt ấy.

Chúng **đã được thay** bằng các lượt sau trên cùng bộ Yoochoose —
`SC3_20260807-171710-156` (925 byte) và bốn biến thể phá vỡ hoà
`_item-asc` / `_item-desc` / `_utility-desc` / `_file` — nên số tầng B đang trích
trong `THIET_KE_THUC_NGHIEM.md` **có hiện vật đỡ**. Giữ ba thư mục rỗng lại thay
vì xoá, để dấu vết không bị mất; nhưng **không lượt nào trong ba lượt ấy trích
được**.

Cách chạy an toàn trên mount này: đặt `IUNO_RESULTS_DIR` trỏ vào đĩa cục bộ,
`run_scenario.sh` sẽ chép về `results/` rồi **kiểm cỡ tệp** và thoát 7 nếu lệch.
