import hashlib
import json
import sys
import zipfile

import pyzipper


OPENERS = {"aes": pyzipper.AESZipFile, "zip_crypto": zipfile.ZipFile}


def read_entries(archive):
    entries = []
    for info in archive.infolist():
        content = archive.read(info)
        entries.append({
            "name": info.filename,
            "file_size": info.file_size,
            "compress_size": info.compress_size,
            "date_time": list(info.date_time),
            "length": len(content),
            "sha256": hashlib.sha256(content).hexdigest(),
        })
    return entries


def read_entry_digests(archive):
    names = hashlib.sha256()
    content = hashlib.sha256()
    count = 0
    for info in archive.infolist():
        if count:
            names.update(b"\n")
            content.update(b"\n")
        names.update(info.filename.encode("utf-8"))
        content.update(hashlib.sha256(archive.read(info)).hexdigest().encode("ascii"))
        count += 1
    return {"count": count, "names_sha256": names.hexdigest(), "content_sha256": content.hexdigest()}


def main(path, encryption, result_mode):
    # The password arrives on stdin: argv would show it in the process list.
    password = sys.stdin.buffer.read()
    try:
        with OPENERS[encryption](path) as archive:
            archive.setpassword(password)
            result = read_entry_digests(archive) if result_mode == "digests" else {"entries": read_entries(archive)}
    except Exception as error:
        print(json.dumps({"error": type(error).__name__, "message": str(error)}))
        return 1
    print(json.dumps(result))
    return 0


if __name__ == "__main__":
    sys.exit(main(*sys.argv[1:]))
