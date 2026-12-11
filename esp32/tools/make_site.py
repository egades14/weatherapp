#!/usr/bin/env python3
"""Collects the firmware images, their ESP Web Tools manifest and the install page into one directory.

Usage, in esp32/ after `pio run -e xiao`: python3 tools/make_site.py fw-N ../site
The flash layout comes from `pio project metadata`. No image may touch the settings (NVS) or the
queue, so an update keeps both.
"""
import json
import os
import shutil
import subprocess
import sys

NVS = (0x9000, 0xE000)
APP_MAX = 0x1E0000  # partitions.csv


def main():
    version, out = sys.argv[1], sys.argv[2]
    meta = json.loads(subprocess.check_output(["pio", "project", "metadata", "-e", "xiao", "--json-output"]))
    env = meta["xiao"]
    extra = env.get("extra", {})
    images = [(int(i["offset"], 16), i["path"]) for i in extra["flash_images"]]
    app_offset = int(extra.get("application_offset", "0x10000"), 16)
    app = os.path.join(os.path.dirname(env["prog_path"]), "firmware.bin")
    images.append((app_offset, app))
    images.sort()

    os.makedirs(os.path.join(out, "fw"), exist_ok=True)
    parts = []
    for offset, path in images:
        size = os.path.getsize(path)
        if offset < NVS[1] and offset + size > NVS[0]:
            sys.exit("%s at 0x%x would overwrite the settings" % (path, offset))
        name = os.path.basename(path)
        shutil.copy(path, os.path.join(out, "fw", name))
        parts.append({"path": "fw/" + name, "offset": offset})
        print("0x%06x %7d %s" % (offset, size, name))
    if os.path.getsize(app) > APP_MAX:
        sys.exit("firmware.bin does not fit the app partition")

    manifest = {
        "name": "Lounassää-tallentaja",
        "version": version,
        "new_install_prompt_erase": True,
        "builds": [{"chipFamily": "ESP32-C3", "parts": parts}],
    }
    with open(os.path.join(out, "manifest.json"), "w", encoding="utf-8") as f:
        json.dump(manifest, f, ensure_ascii=False, indent=2)
    page = open(os.path.join("site", "index.html"), encoding="utf-8").read().replace("@VERSION@", version)
    with open(os.path.join(out, "index.html"), "w", encoding="utf-8") as f:
        f.write(page)


main()
