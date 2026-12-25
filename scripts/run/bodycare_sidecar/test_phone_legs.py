from unittest import TestCase
from unittest.mock import patch
import numpy as np
from phone_legs import PhoneLegs, fuse


class PhoneTests(TestCase):
    def setUp(self):
        self.p = PhoneLegs()
        self.p.token = "test"
        self.p.expires = 500
        self.images = {}
        for name in ("sit","stand"):
            x = np.zeros((240,320),np.uint8)
            x[20:210,60:100]=180
            if name=="sit":
                x[20:90,60:260]=180
            else:
                x[20:210,190:230]=180
            self.images[name]=x

    def test_templates_expiry_and_stop(self):
        with patch("phone_legs.time.monotonic") as clock:
            clock.return_value=100
            self.assertFalse(self.p.accept("wrong",self.images["sit"]))
            self.p.accept("test",self.images["sit"])
            for mode in ("sit","stand"):
                self.p.command(mode)
                for i in range(10):
                    clock.return_value+=.25
                    self.p.accept("test",self.images[mode])
            self.assertEqual(len(self.p.refs),2)
            for mode in ("sit","stand"):
                for _ in range(3):
                    clock.return_value+=.25
                    self.p.accept("test",self.images[mode])
                self.assertEqual(self.p.status()["hint"],mode)
            clock.return_value+=2
            self.assertFalse(self.p.status()["live"])
            self.assertEqual(self.p.status()["hint"],"unknown")
            self.p.accept("test",None)
            self.assertFalse(self.p.refs)
            self.assertFalse(self.p.accept("test",self.images["sit"]))

    def test_fusion(self):
        phone=dict(hint="stand",mode="",live=True)
        for hint,present,expected in [("sit",True,"unknown"),("unknown",True,"stand"),
                                     ("stand",True,"stand"),("unknown",False,"unknown")]:
            sample=dict(sit_stand_hint=hint,present=present)
            fuse(sample,None,phone)
            self.assertEqual(sample["sit_stand_hint"],expected)
        sample=dict(sit_stand_hint="sit",present=True)
        fuse(sample,None,dict(phone,live=False))
        self.assertEqual(sample["sit_stand_hint"],"sit")
        fuse(sample,None,dict(phone,mode="stand"))
        self.assertEqual(sample["sit_stand_hint"],"unknown")
        self.assertTrue(sample["calibrating"])
