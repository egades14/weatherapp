# PlatformIO pre-script: the firmware version comes from the FW_VERSION environment variable
# (CI sets fw-<run number>); local builds are "dev".
Import("env")  # noqa: F821  (provided by PlatformIO)
import os

version = os.environ.get("FW_VERSION", "").strip() or "dev"
env.Append(CPPDEFINES=[("FW_VERSION", env.StringifyMacro(version))])  # noqa: F821
print("Firmware version: " + version)
