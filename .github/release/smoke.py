"""Read-only checks for a tagged Cloud Run revision or the live portal."""

import json
import re
import time
from http.client import HTTPException, HTTPSConnection
from urllib.parse import urlsplit


def _get(host, path, types, limit):
    # A direct connection keeps every request on the same host and never follows redirects.
    connection = HTTPSConnection(host, timeout=15)
    try:
        connection.request("GET", path, headers={"Cache-Control": "no-cache"})
        response = connection.getresponse()
        if response.status in (408, 425, 429) or response.status >= 500:
            raise ConnectionError(f"HTTP {response.status}")
        if response.status != 200:
            raise RuntimeError(f"Smoke check expected 200, got HTTP {response.status}")
        if response.headers.get_content_type() not in types:
            raise RuntimeError("Unexpected content type in smoke check")
        body = response.read(limit + 1)
        if not body.strip() or len(body) > limit:
            raise RuntimeError("Empty or oversized smoke check response")
        return body
    finally:
        connection.close()


def check(url):
    """Raise on an unhealthy API, missing portal shell, or broken JS entry point."""
    origin = urlsplit(url)
    if (origin.scheme != "https" or not origin.hostname or origin.username is not None
            or origin.port not in (None, 443) or origin.path not in ("", "/")
            or origin.query or origin.fragment):
        raise ValueError("Expected an HTTPS origin")
    host = origin.hostname
    for attempt in range(4):
        try:
            health = json.loads(_get(host, "/api/health", {"application/json"}, 4096))
            if not isinstance(health, dict) or health.get("status") != "UP":
                raise RuntimeError("API is not ready")
            html = _get(host, "/index.html", {"text/html"}, 256 * 1024)
            script = re.search(rb"""<script\b[^>]*\ssrc=["'](/assets/[\w.-]+\.js)["']""", html)
            if not script or not re.search(rb"""<div\b[^>]*\sid=["']root["']""", html):
                raise RuntimeError("Portal root or JavaScript entry point is missing")
            _get(host, script[1].decode("ascii"), {"text/javascript", "application/javascript"},
                 8 * 1024 * 1024)
            return
        except (OSError, HTTPException):
            if attempt == 3:
                raise RuntimeError("Portal unavailable after four attempts") from None
            time.sleep(2 ** attempt)
