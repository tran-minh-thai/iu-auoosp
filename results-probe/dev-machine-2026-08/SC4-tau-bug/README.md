# SC4 — hiện vật đã phát hiện lỗi `kendallTauB`, 2026-08-11

> **SỐ `tau` TRONG THƯ MỤC NÀY SAI. Giữ lại làm bằng chứng, không được trích.**

`SC4_20260811-202852-069` (bộ SDB6) là lượt chạy đã lộ lỗi: arm chứng đồng nhất —
so một lượt chạy với **chính nó** — in ra `kendall_tau_b_over_union = 0.9947`,
trong khi giá trị duy nhất khả dĩ là `1.0`.

Nguyên nhân: mẫu số của tau-b **cộng** các cặp hoà thay vì **trừ**, và cộng nhầm
phía. Hướng sai lệch chứng minh được — mẫu cũ trừ mẫu mới bằng
`both·(2p + both + xOnly + yOnly) ≥ 0` — nên **mọi** tau đã báo đều hụt về phía 0.
Kiểm số trên 18 742 ca ngẫu nhiên: 0 ca ngược hướng, 10 660 ca bị hụt.

Lượt tương ứng đã sửa: `results/SC4_20260811-203126-951/` (arm chứng đọc 1,0).
Ảnh hưởng tới các số tau đã trích trong tài liệu: xem khối SỬA ở
`THIET_KE_THUC_NGHIEM.md`.
