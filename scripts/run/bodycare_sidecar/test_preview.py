from unittest import TestCase
from unittest.mock import patch
from types import SimpleNamespace as Obj
import mediapipe as mp
import numpy as np
from posture import ChairContext


class PreviewTests(TestCase):
    def test_labels_and_expiry(self):
        model = ChairContext(mp)
        self.addCleanup(model.close)
        image = np.zeros((120,160,3),np.uint8)
        def item(name, score):
            return Obj(categories=[Obj(category_name=name, score=score)])
        found = Obj(detections=[item("cell phone",.38),item("bottle",.51),item("cup",.1)])
        with patch.object(model.detector,"detect",return_value=found) as detect:
            self.assertEqual(model.preview_objects(image),["Bottle","Phone"])
            detect.return_value = Obj(detections=[])
            model.small_seen = {name:t-2 for name,t in model.small_seen.items()}
            self.assertEqual(model.preview_objects(image),[])
        self.assertEqual(model.hands(image),[])
