from pathlib import Path
from tempfile import TemporaryDirectory
from unittest import TestCase
from unittest.mock import patch
from calibration import CalibrationStore
from gaze import measure,match
from control import ControlState


class ScreenTests(TestCase):
    def test_profiles(self):
        with TemporaryDirectory() as tmp:
            path = Path(tmp)/'test.json'
            cal = CalibrationStore(path)
            cal.data["yaw0"] = 9
            for i,yaw in enumerate((0,-25,-50),1):
                name = f"screen{i}"
                previous = cal.begin(name)
                for _ in range(32):
                    cal.ingest_neutral(yaw,14,0,70,.24)
                    measure([None,(.03,-.01,14)],cal.data,True)
                self.assertIsNone(cal.finish(name,previous))
            saved = CalibrationStore(path)
            self.assertEqual(saved.data["yaw0"],9)
            profiles = saved.data["profiles"]
            self.assertEqual(len(profiles),3)
            for i,yaw in enumerate((0,-25,-50),1):
                self.assertEqual(match([None,(.03,-.01,14)],profiles,yaw,14)[0],f"screen{i}")
            self.assertIsNone(match([None,None],profiles,-25,14))
            self.assertIsNone(match([None,(.03,-.01,14)],profiles,-37.5,14))
            previous = saved.begin("screen1")
            self.assertTrue(saved.finish("screen1",previous))
            self.assertEqual(saved.data,previous)

    def test_delay(self):
        c=ControlState()
        c.camera_state="live"
        with patch("control.time.monotonic",return_value=1):
            self.assertTrue(c.request("screen2")[0])
            self.assertEqual(c.active(),(False,None))
        with patch("control.time.monotonic",return_value=3):
            self.assertEqual(c.active(),(False,"screen2"))
