# SC38 — quét dấu, 2026-08-11

Đo lại sau khi phát hiện kết luận cũ (*"tham lam chậm hơn 1,4–4,1 lần"*) rút từ
**bốn bộ một chuỗi**. Quét thêm bộ nhiều chuỗi thì **dấu đổi chiều**: tham lam
nhanh hơn 17,9–45,9 phần trăm trên SDB2/4/6/8 và baby, chậm hơn 25,9 phần trăm
trên DNA2.

**Lượt bị loại, không được trích:** SC38_20260811-205143-443 — trôi giữa hai lần chính
xác **14,2 phần trăm**, vượt sàn 10 phần trăm, nên thứ tự đo đang chi phối. Đã
chạy lại SDB2 ba lần (trôi 5,0–5,6) thay vì báo cáo lượt ấy. Cột
`drift_exceeds_floor` trong `raw_results.csv` là chỗ đọc điều này, không phải
chú thích ngoài lề.

Kết luận cuối **không** dựa trên bảng thời gian này mà trên SC36: chính sách từ
chối tham lam ở **cả sáu** bộ, nên khoản tiết kiệm kia không lấy được. Xem
`CHUNG_MINH.md` mục 9i.
