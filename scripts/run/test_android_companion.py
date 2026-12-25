"""Run with the Body Care venv after installing both debug and androidTest APKs.
Requires one USB phone and an idle camera sidecar. Uses synthetic inputs only.
"""
import base64, wave, sys, os, subprocess as sp, urllib.parse
from pathlib import Path


def main():
    import cv2
    os.chdir(Path(__file__).resolve().parents[2])
    sys.path.insert(0,'scripts/run/bodycare_sidecar')
    from control import ControlState,start_control_server
    s=ControlState(8766)
    server=start_control_server(s)
    assert server
    adb=os.environ['LOCALAPPDATA']+'/Android/Sdk/platform-tools/adb.exe'
    def run(*cmd,**kwargs):
        return sp.run([adb,*cmd],check=True,timeout=110,**kwargs)
    try:
        qr=cv2.QRCodeDetector().detectAndDecode(cv2.imread('.cache/voice/pair-tailscale.png'))[0]
        assert qr.startswith('caltvoice://')
        with wave.open('.cache/voice/test.wav') as w: data=base64.b64encode(w.readframes(w.getnframes())).decode()
        fixture='\n'.join([qr,data,s.phone.command('pair')['qr'],urllib.parse.urlsplit(qr).hostname])
        run('shell','-T','run-as com.calt.focus sh -c "mkdir -p cache && cat > cache/calt-test-pairing"',input=fixture.encode())
        result = run('shell','am','instrument','-w','com.calt.focus.test/com.calt.focus.probe.BlockerProbe', capture_output=True, text=True)
        for check in ('allowed','blocked','pcVoice','phoneFrames'):
            if check+'=passed' not in result.stdout:
                raise RuntimeError(check+' failed or did not run')
            print(check, 'passed')
    finally:
        run('shell','run-as','com.calt.focus','rm','-f','cache/calt-test-pairing')
        server.shutdown();server.server_close()
        run('shell','am','start','-W','-n','com.calt.focus/.MainActivity')


if __name__ == "__main__":
    main()
