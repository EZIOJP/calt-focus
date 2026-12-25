from unittest import TestCase
from types import SimpleNamespace
from posture import PostureEvidence
from mirrors import empty_day_summary,apply_sample


class ShoulderTests(TestCase):
    def setUp(self):
        self.p = [SimpleNamespace(x=.35,y=.5,z=0,visibility=1) for _ in range(33)]
        self.p[12].x=.65
        self.e = PostureEvidence()
        for t in (0,.35,.7):
            self.e.resolve("stand","unknown",False,.8,t,self.p)

    def test_no_face_or_legs(self):
        day=empty_day_summary("test")
        for i in range(1,31):
            h,_=self.e.resolve("unknown","unknown",False,None,.7+i*.5,self.p)
            apply_sample(day,dict(present=True,sit_stand_hint=h),.5)
        self.assertEqual(day["stand_hint_sec"],15)
        self.assertEqual(day["sit_hint_sec"],0)
        self.assertEqual(self.e.resolve("unknown","unknown",False,None,16,self.p)[0],"unknown")

    def test_turn_sideways(self):
        self.p[12].x=.36
        self.p[12].z=.29
        self.assertEqual(self.e.resolve("unknown","unknown",False,None,1,self.p)[0],"stand")

    def test_missing_and_cold_start(self):
        self.assertEqual(self.e.resolve("unknown","unknown",False,None,1,None)[0],"unknown")
        self.assertEqual(self.e.resolve("unknown","unknown",False,None,1.2,self.p)[0],"unknown")

    def test_downward_motion(self):
        self.p[11].y=self.p[12].y=.65
        self.assertEqual(self.e.resolve("unknown","unknown",False,None,1,self.p)[0],"unknown")

    def test_sitting(self):
        self.assertNotEqual(self.e.resolve("unknown","sit",False,None,1,self.p)[0],"stand")
