#!/usr/bin/env python3
"""Verify a SnapTask update.json envelope against the embedded public key."""
import argparse
import base64
import hashlib
import json
import re
from pathlib import Path

from cryptography.exceptions import InvalidSignature
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--key", required=True, help="X.509 SPKI DER public key (public-key.der)")
    parser.add_argument("--envelope", required=True, help="update.json envelope")
    parser.add_argument("--apk", help="Optional local APK to check against size/sha256")
    parser.add_argument("--tag", help="Require a production URL, version and asset name for this release")
    args = parser.parse_args()

    pin = Path(args.key).read_bytes()
    key = serialization.load_der_public_key(pin)
    if not isinstance(key, ec.EllipticCurvePublicKey) or not isinstance(key.curve, ec.SECP256R1):
        raise SystemExit("Public key must be ECDSA P-256")
    if key.public_bytes(serialization.Encoding.DER, serialization.PublicFormat.SubjectPublicKeyInfo) != pin:
        raise SystemExit("Public key DER is not canonical X.509 SPKI")

    raw = Path(args.envelope).read_bytes()
    if not 2 <= len(raw) <= 128 * 1024:
        raise SystemExit("Envelope exceeds the Android size limit or is empty")
    envelope = json.loads(raw.decode("utf-8"))
    if set(envelope) != {"payload", "signature"}:
        raise SystemExit("Envelope must contain exactly payload and signature")
    payload = base64.b64decode(envelope["payload"], validate=True)
    signature = base64.b64decode(envelope["signature"], validate=True)
    try:
        key.verify(signature, payload, ec.ECDSA(hashes.SHA256()))
    except InvalidSignature as exc:
        raise SystemExit("Invalid signature") from exc

    manifest = json.loads(payload)
    print(f"signature OK; versionName={manifest['versionName']} versionCode={manifest['versionCode']} revision={manifest['revision']}")
    print(f"apkUrl={manifest['apkUrl']}")
    print(f"size={manifest['size']} sha256={manifest['sha256']}")
    if not re.fullmatch(r"[0-9a-f]{64}", manifest["sha256"]):
        raise SystemExit("sha256 must be 64 lowercase hex characters")
    if args.apk:
        apk = Path(args.apk)
        digest = hashlib.sha256()
        with apk.open("rb") as stream:
            for block in iter(lambda: stream.read(1024 * 1024), b""):
                digest.update(block)
        if apk.stat().st_size != manifest["size"] or digest.hexdigest() != manifest["sha256"]:
            raise SystemExit(f"APK mismatch: size={apk.stat().st_size} sha256={digest.hexdigest()}")
        print("APK size and SHA-256 match")
    if args.tag:
        name = f"{manifest['sha256']}.apk"
        url = f"https://github.com/Roberto239/SnapTask-releases/releases/download/{args.tag}/{name}"
        if not args.apk or Path(args.apk).name != name or manifest["apkUrl"] != url or args.tag != "v" + manifest["versionName"]:
            raise SystemExit("Production tag, asset name or URL mismatch")


if __name__ == "__main__":
    main()
