"""Local-only dictation worker. PCM16LE mono 16 kHz via stdin. No audio files."""
import json
import secrets
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
VOICE = ROOT / ".cache" / "voice"


def pair(refresh=False):
    import qrcode
    import socket, ssl, hashlib
    key = (VOICE/"token").read_text(encoding="ascii").strip() if refresh else secrets.token_urlsafe(32)
    if len(key) != 43:
        raise ValueError("Invalid voice pairing key")
    crt = ROOT / "data/productivity/behavior/hub_tls/hub.crt"
    pin = hashlib.sha256(ssl.PEM_cert_to_DER_cert(crt.read_text())).hexdigest()
    with socket.socket(socket.AF_INET,socket.SOCK_DGRAM) as sock:
        sock.connect(("192.0.2.1",9))
        host=sock.getsockname()[0]
    import ipaddress
    addresses = {"pair.png": host}
    tailnet = ipaddress.ip_network("100.64.0.0/10")
    for info in socket.getaddrinfo(socket.gethostname(), None, socket.AF_INET):
        ip = info[4][0]
        if ipaddress.ip_address(ip) in tailnet:
            addresses["pair-tailscale.png"] = ip
            break
    for filename, address in addresses.items():
        ctx = ssl.create_default_context(cafile=str(crt))
        with socket.create_connection((address, 8768), timeout=4) as raw:
            with ctx.wrap_socket(raw, server_hostname=address) as conn:
                if hashlib.sha256(conn.getpeercert(True)).hexdigest() != pin:
                    raise ValueError("Restart the phone hub before pairing")
        qrcode.make(f"caltvoice://{address}:8768/{key}/{pin}").save(VOICE/filename)
    if not refresh:
        (VOICE/"token").write_text(key,encoding="ascii")


def transcribe():
    import numpy as np
    from faster_whisper import WhisperModel
    audio = np.frombuffer(sys.stdin.buffer.read(960000),dtype="<i2").astype(np.float32)/32768.
    model = WhisperModel(str(VOICE/"base"),device="cpu",compute_type="int8",
                         cpu_threads=4,local_files_only=True)
    segments,info = model.transcribe(audio,beam_size=3,condition_on_previous_text=False,
                                     vad_filter=True,vad_parameters={"min_silence_duration_ms":500})
    text = "".join(s.text for s in segments if s.no_speech_prob < .65).strip()
    print(json.dumps({"text":text, "language": info.language if text else None},ensure_ascii=True))


if __name__ == "__main__":
    if sys.argv[1:] in (["--pair"], ["--refresh-qr"]):
        pair(refresh=sys.argv[1] == "--refresh-qr")
    else:
        transcribe()
