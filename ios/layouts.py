"""Reuse the project's CLDR tables without shipping a Java runtime."""
import json
from pathlib import Path
import shutil

src = Path("../android/keyboard/src/main")
java = (src / "java/eu/pulzargames/keyboard/LayoutData.java").read_text()
rows = []
for raw in java.split("out.add(new KeyboardLayout(")[1:]:
    fields = json.loads("[" + raw.split("));\n")[0] + "]")
    assert len(fields) == 13
    rows.append(fields[:4] + fields[6:])
assert len(rows) == 140
Path("App/Layouts.json").write_text(json.dumps(rows,ensure_ascii=False))
shutil.copy(src / "assets/licenses/Unicode-CLDR.txt", "App/")
