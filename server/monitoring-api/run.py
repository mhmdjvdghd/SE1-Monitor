#!/usr/bin/env python3
"""Entry point used by systemd and local development."""

from se1_server import main

if __name__ == "__main__":
    raise SystemExit(main())
