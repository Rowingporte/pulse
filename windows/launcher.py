import sys

from pulse_desktop.__main__ import _run_tool, main

if __name__ == "__main__":
    code = _run_tool()
    sys.exit(main() if code is None else code)
