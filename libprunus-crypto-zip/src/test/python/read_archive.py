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


def main(path, encryption):
    # The password arrives on stdin: argv would show it in the process list.
    password = sys.stdin.buffer.read()
    try:
        with OPENERS[encryption](path) as archive:
            archive.setpassword(password)
            result = {"entries": read_entries(archive)}
    except Exception as error:
        print(json.dumps({"error": type(error).__name__, "message": str(error)}))
        return 1
    print(json.dumps(result))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1], sys.argv[2]))
