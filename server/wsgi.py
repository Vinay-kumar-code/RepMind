"""Production WSGI entry point."""
import os
from app import create_app

application = create_app(
    os.environ.get("REPMIND_DB", "data/repmind.sqlite3"),
    os.environ.get("REPMIND_ADMIN_TOKEN", ""),
)
