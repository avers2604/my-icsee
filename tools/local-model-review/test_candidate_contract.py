import copy
import unittest
from candidate_contract import classify


def tensor(index, shape, dtype=0):
    return dict(index=index, shape=shape, type_code=dtype, shape_signature=[], is_variable=False)


def report():
    return dict(inputs=[tensor(0, [1,320,320,3],3)], outputs=[tensor(12,[1,25,4]), tensor(13,[1,25]), tensor(14,[1,25]), tensor(15,[1])])


class ContractTest(unittest.TestCase):
    def test_four_outputs_order_independent(self):
        data = report()
        data['outputs'].reverse()
        result = classify(data)
        self.assertEqual(result['shape_status'], 'POSTPROCESSED_SHAPE_CANDIDATE')
        self.assertEqual(result['capacity'], 25)
        self.assertEqual(result['vector_tensor_indices'], [13,14])
        self.assertFalse(result['tensor_contract_verified'])
        self.assertFalse(result['runtime_authorized'])

    def test_original_raw_outputs(self):
        data = report()
        data['outputs'] = [tensor(593,[1,19206,90]), tensor(596,[1,19206,4])]
        result = classify(data)
        self.assertEqual(result['shape_status'],'RAW_OUTPUTS_UNSUPPORTED')
        self.assertEqual(result['output_bytes'],7221456)
        self.assertFalse(result['runtime_authorized'])

    def test_reject_incompatible_metadata(self):
        for field, value in [('shape',[1,65,4]), ('type_code',3), ('shape_signature',[-1,25,4]), ('is_variable',True), ('index',13)]:
            with self.subTest(field=field):
                data=report(); data['outputs'][0][field]=value
                self.assertEqual(classify(data)['shape_status'],'INCOMPATIBLE')
        data=report(); data['outputs'][1]['shape']=[1,24]
        self.assertEqual(classify(data)['shape_status'],'INCOMPATIBLE')
        data=report(); data['inputs'][0]['shape']=[1,256,256,3]
        self.assertEqual(classify(data)['shape_status'],'INCOMPATIBLE')
        data=report(); data['outputs'].append(tensor(16,[1]))
        self.assertEqual(classify(data)['shape_status'],'INCOMPATIBLE')

    def test_invalid_dimension(self):
        data=report(); data['outputs'][0]['shape']=[1,0,4]
        self.assertEqual(classify(data)['shape_status'],'INCOMPATIBLE')

if __name__=='__main__': unittest.main()
