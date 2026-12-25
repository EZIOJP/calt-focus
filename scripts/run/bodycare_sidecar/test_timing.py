import unittest
from unittest.mock import patch
from tempfile import TemporaryDirectory
from pathlib import Path
from mirrors import MirrorWriter


class TimerTest(unittest.TestCase):
    def test_sessions(self):
        with TemporaryDirectory() as tmp, patch("mirrors.time.monotonic") as clock:
            writer = MirrorWriter(Path(tmp))
            def tick(t, hint, present=True, cal=None):
                clock.return_value = t
                writer.write_sample(dict(present=present, sit_stand_hint=hint, calibrating=cal))
            for t in range(11):
                tick(t,"sit")
            tick(11,"unknown")
            tick(12,"sit",False)
            tick(13,"sit",True,"sit")
            for t in range(14,20):
                tick(t,"stand")
            tick(50,"stand")
            tick(51,"sit")
            writer = MirrorWriter(Path(tmp))
            tick(52,"sit")
            self.assertEqual(writer.summary["sit_hint_sec"],10)
            self.assertEqual(writer.summary["stand_hint_sec"],5)
