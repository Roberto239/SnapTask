#!/usr/bin/env python3
"""Sign a SnapTask update manifest (payload JSON) into the update.json envelope.

The private key is read from outside the repository and never printed.
"""
import argparse
import base64
import json
from pathlib import Path

from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--key", required=True, help="ECDSA P-256 private key PEM (outside repo)")
    parser.add_argument("--payload", required=True, help="Manifest payload JSON (bytes are signed as-is)")
    parser.add_argument("--out", required=True, help="Output envelope update.json")
    args = parser.parse_args()

    key = serialization.load_pem_private_key(Path(args.key).read_bytes(), password=None)
    if not isinstance(key, ec.EllipticCurvePrivateKey) or not isinstance(key.curve, ec.SECP256R1):
        raise SystemExit("Private key must be ECDSA P-256 (prime256v1)")
    payload = Path(args.payload).read_bytes()
    if not 2 <= len(payload) <= 128 * 1024:
        raise SystemExit("Payload size is outside 2..131072 bytes")
    manifest = json.loads(payload)
    if not isinstance(manifest, dict):
        raise SystemExit("Payload must be a JSON object")
    signature = key.sign(payload, ec.ECDSA(hashes.SHA256()))
    envelope = {
        "payload": base64.b64encode(payload).decode("ascii"),
        "signature": base64.b64encode(signature).decode("ascii"),
    }
    Path(args.out).write_text(json.dumps(envelope, separators=(",", ":")) + "\n", encoding="utf-8")
    print(f"wrote {args.out}: payload={len(payload)} bytes, signature={len(signature)} bytes")


if __name__ == "__main__":
    main()
