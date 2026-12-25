import unittest
from types import SimpleNamespace
from posture import aligned, leg_pose, PostureEvidence


def point(x,y,z=0):
    return SimpleNamespace(x=x,y=y,z=z,visibility=1)


class PostureTests(unittest.TestCase):
    def test_legs(self):
        pose = [point(.5,.5) for _ in range(33)]
        for i in (23,24):
            pose[i] = point(.5,.35)
            pose[i+2] = point(.5,.6)
            pose[i+4] = point(.5,.9)
        self.assertEqual(leg_pose(pose,pose),"stand")
        for i in (23,24):
            pose[i] = point(.5,.6,.3)
        self.assertEqual(leg_pose(pose,pose),"sit")
        for i in (27,28):
            pose[i].y = 1.15
        self.assertEqual(leg_pose(pose,pose),"unknown")

    def test_chair(self):
        pose = [point(.5,.5) for _ in range(33)]
        self.assertTrue(aligned((.2,.3,.8,.9),pose))
        self.assertFalse(aligned((.7,.3,.9,.9),pose))
        evidence = PostureEvidence()
        for t in [1,1.4,1.8]:
            self.assertEqual(evidence.resolve("unknown","unknown",True,None,t)[0],"unknown")

    def test_debounce_and_conflict(self):
        evidence = PostureEvidence()
        for t,expected in [(1,"unknown"),(1.35,"unknown"),(1.7,"stand"),(3,"unknown")]:
            self.assertEqual(evidence.resolve("unknown","stand",True,None,t)[0],expected)
        self.assertEqual(evidence.resolve("sit","stand",True,.1,3.2)[0],"unknown")
        self.assertEqual(evidence.resolve("stand","unknown",True,.61,3.3)[0],"unknown")


if __name__ == "__main__":
    unittest.main()
