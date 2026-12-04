from pathlib import Path
from zipfile import ZipFile, ZIP_DEFLATED
import sys
root = Path(__file__).resolve().parents[1]
channel = root / "channel"
output = Path(sys.argv[1] if len(sys.argv) > 1 else root / "CloudStream-Roku.zip")
output.parent.mkdir(parents=True, exist_ok=True)
with ZipFile(output, "w", ZIP_DEFLATED) as z:
    for path in sorted(channel.rglob("*")):
        if path.is_file():
            z.write(path, path.relative_to(channel).as_posix())
with ZipFile(output) as z:
    assert z.testzip() is None
    assert {"manifest", "source/main.brs", "components/CloudStreamScene.xml", "components/BridgeTask.xml"} <= set(z.namelist())
print(output)
