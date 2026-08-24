"""Chay MAUE-Miner.py NGUYEN VAN, chi stub cac import ma duong SDB khong dung."""
import sys, types
from datetime import datetime
from pathlib import Path

# --- stub cac module khong co, va khong duoc duong SDB goi ---
for name in ("pm4py", "pm4py.objects", "pm4py.objects.log", "pm4py.objects.log.importer",
             "pm4py.objects.log.importer.xes"):
    m = types.ModuleType(name); sys.modules[name] = m
sys.modules["pm4py.objects.log.importer.xes"].importer = types.SimpleNamespace()
mp = types.ModuleType("memory_profiler")
mp.memory_usage = lambda f, **k: (f(), 0.0)[1]
sys.modules["memory_profiler"] = mp
np = types.ModuleType("numpy")
np.random = types.SimpleNamespace(randint=lambda *a, **k: [])
sys.modules["numpy"] = np
# dateutil.parser.parse: dung cho MOT chuoi hang so, tra ve datetime that
du = types.ModuleType("dateutil"); pr = types.ModuleType("dateutil.parser")
pr.parse = lambda s: datetime.fromisoformat(s)
du.parser = pr
sys.modules["dateutil"] = du; sys.modules["dateutil.parser"] = pr

src = Path("third_party/maue/MAUE-Miner.py").read_text(encoding="utf-8", errors="replace")
src = src.replace('read_file("../dataset/SDB2.txt")', f'read_file("{sys.argv[1]}")')
src = src.replace('compose_timestamp_scalability(log_data, "../dataset/SDB2_NoExt.txt")',
                  f'compose_timestamp_scalability(log_data, "{sys.argv[2]}")')
if len(sys.argv) > 3:
    src = src.replace("mineau = 1500", f"mineau = {sys.argv[3]}")
exec(compile(src, "MAUE-Miner.py", "exec"), {"__name__": "__main__"})
