#!/usr/bin/env python3
"""
Record how a real WebDAV server answers the requests Bloom's client makes, for WebDavRecordedTest.

    scripts/record-webdav-fixtures.py nextcloud http://127.0.0.1:8082/remote.php/dav/files/alex alex PASSWORD

Writes app/src/test/resources/webdav/<name>.txt. Use a throwaway account: the script creates and
deletes a folder named bloom-recording under the given address. Only the headers the client reads
are kept, so no cookie or session value ends up in the repository.
"""
import base64
import http.client
import pathlib
import sys
from urllib.parse import quote, urlsplit

KEPT_HEADERS = ("content-type", "etag", "location", "www-authenticate")
PROPFIND = ('<?xml version="1.0" encoding="utf-8"?><propfind xmlns="DAV:"><prop>'
            "<resourcetype/><getetag/><getlastmodified/><getcontentlength/></prop></propfind>")

name, address, user, password = sys.argv[1:5]
url = urlsplit(address.rstrip("/") + "/bloom-recording")
AUTH = {"Authorization": "Basic " + base64.b64encode(f"{user}:{password}".encode()).decode()}
blocks = []


def send(method, path="", headers=None, body=None, auth=True, record=None):
    conn = http.client.HTTPConnection(url.netloc, timeout=20)
    conn.request(method, url.path + quote(path), body=body, headers={**(AUTH if auth else {}), **(headers or {})})
    answer = conn.getresponse()
    text = answer.read().decode()
    conn.close()
    if record:
        kept = [f"{k}: {v}" for k, v in answer.getheaders() if k.lower() in KEPT_HEADERS]
        blocks.append("\n".join([f"### {record}", str(answer.status), *kept, "", text.strip()]))
        print(f"{record:20} {answer.status}")
    return answer


def propfind(path, depth, **kw):
    headers = {"Depth": depth, "Content-Type": "application/xml; charset=utf-8"}
    return send("PROPFIND", path, headers, PROPFIND, **kw)


def dest(path):
    return {"Destination": url.geturl() + quote(path), "Overwrite": "F"}


send("DELETE")
send("MKCOL")
send("PUT", "/inbox.org", body="* Inbox\n")
send("PUT", "/50% of #1 café.org", body="* Odd name\n")
send("MKCOL", "/projects")
send("MKCOL", "/.git")

propfind("/", "1", auth=False, record="no-password")
propfind("/", "1", record="list")
propfind("/inbox.org", "0", record="stat")
propfind("/gone.org", "0", record="stat-missing")
send("GET", "/inbox.org", record="get")
send("PUT", "/new.org", {"If-None-Match": "*"}, "* New\n", record="put-new")
send("PUT", "/new.org", {"If-None-Match": "*"}, "* Again\n", record="put-taken")
send("PUT", "/inbox.org", {"If-Match": '"stale"'}, "* Stale\n", record="put-stale")
send("PUT", "/a/b/deep.org", {"If-None-Match": "*"}, "* Deep\n", record="put-no-parent")
send("MKCOL", "/a/b", record="mkcol-no-parent")
send("MKCOL", "/a", record="mkcol")
send("MKCOL", "/a", record="mkcol-exists")
send("MOVE", "/new.org", {**dest("/moved.org"), "If-Match": '"stale"'}, record="move-stale")
send("PUT", "/new.org", body="* New\n")
send("DELETE", "/moved.org")
send("MOVE", "/new.org", dest("/inbox.org"), record="move-taken")
send("MOVE", "/new.org", dest("/no/such/new.org"), record="move-no-parent")
send("MOVE", "/new.org", dest("/moved.org"), record="move")
send("DELETE", "/moved.org", {"If-Match": '"stale"'}, record="delete-stale")
send("PUT", "/moved.org", body="* New\n")
send("DELETE", "/moved.org", record="delete")
send("DELETE", "/moved.org", record="delete-missing")
send("DELETE")

out = pathlib.Path(__file__).parent.parent / "app/src/test/resources/webdav" / f"{name}.txt"
out.parent.mkdir(parents=True, exist_ok=True)
out.write_text("\n\n".join(blocks) + "\n")
print(f"wrote {out}")
