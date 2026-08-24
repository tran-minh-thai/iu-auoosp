# SC1 — kiểm tính bác bỏ được (mutation test), 2026-08-11

> **SỐ TRONG HAI THƯ MỤC NÀY CỐ Ý SAI. KHÔNG ĐƯỢC TRÍCH NHƯ KẾT QUẢ.**

Một bộ kiểm chưa từng bắt được gì thì chưa chứng thực được gì (quy tắc §10).
Hai lượt dưới đây chạy SC1 trên một `WmnosWindowDP` **đã bị tiêm lỗi**, để xem
bộ kiểm có bắt được không. Mã đã khôi phục và biên dịch lại ngay sau đó.

| thư mục | đột biến tiêm vào | bộ kiểm phản ứng |
|---|---|---|
| `SC1_20260811-202000-638` | trả về `value[bestState] * 0.99` — sai 1 % | **bắt được**: cả 6 cấu hình báo `LỆCH` (191/193/163/134/144/131) **và** `HỎNG` chứng chỉ |
| `SC1_20260811-202020-794` | giá trị đúng, nhưng cắt bớt 1 phần tử khỏi chứng chỉ | **bắt được sớm hơn**: `SelectionResult` ném ngay — *"selectedIndices has 3 entries but selectedCount is 4"*, chưa kịp vào bảng |

Kết luận: bộ kiểm của SC1 **bác bỏ được**, ở cả hai tầng — giá trị và chứng chỉ.
Lượt SC1 hợp lệ (mã không tiêm lỗi) là `results/SC1_20260811-201921-648/`.
