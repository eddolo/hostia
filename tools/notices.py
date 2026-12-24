"""Create the bundled UI attribution file from the installed dependencies."""
from pathlib import Path
import shutil
portable=Path("portable")
portable.mkdir(exist_ok=True)
shutil.copyfile("node_modules/qrcode.react/LICENSE",portable/"QR-NOTICES.txt")
with (portable/"QR-NOTICES.txt").open("a",encoding="utf8") as notices:
    notices.write("\nQR Code generator library (TypeScript)\nCopyright (c) Project Nayuki.\nMIT License\n\n")
    notices.write("Permission is hereby granted"+Path("node_modules/react/LICENSE").read_text().split("Permission is hereby granted",1)[1])

with (portable/"QR-NOTICES.txt").open("a",encoding="utf8") as out:
    for package in ["react","react-dom","lucide-react","scheduler"]:
        out.write("\n"+package+"\n"+(Path("node_modules")/package/"LICENSE").read_text(encoding="utf8")+"\n")
