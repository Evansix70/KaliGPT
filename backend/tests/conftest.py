import os
import sys
from pathlib import Path

# Ensure backend package is importable
ROOT = Path(__file__).resolve().parents[1]
if str(ROOT) not in sys.path:
    sys.path.insert(0, str(ROOT))

# Use a temp reports file for tests
os.environ.setdefault("REPORTS_FILE", str(ROOT / "data" / "test_reports.json"))
os.environ.setdefault("APP_API_KEY", "")  # disable auth for tests by default
