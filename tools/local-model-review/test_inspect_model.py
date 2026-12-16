import struct
import unittest
from inspect_model import inspect_model


def fixture():
    # Synthetic forward offsets: only the schema fields used by the inspector.
    b = bytearray(b'\0\0\0\0TFL3')
    def align(n):
        b.extend(b'\0' * (-len(b) % n))
    def table(fields):
        align(2)
        vt = len(b)
        b.extend(struct.pack('<HH', 4+2*len(fields), 4+4*len(fields)))
        b.extend(struct.pack('<'+'H'*len(fields), *[4+4*i if v else 0 for i,v in enumerate(fields)]))
        align(4)
        obj = len(b)
        b.extend(struct.pack('<i', obj-vt) + b'\0'*(4*len(fields)))
        return obj, [obj+4+4*i for i in range(len(fields))]
    def vector(values):
        align(4); at=len(b)
        b.extend(struct.pack('<I', len(values)))
        b.extend(struct.pack('<'+'i'*len(values), *values))
        return at
    def link(at, dest):
        struct.pack_into('<I', b, at, dest-at)
    def text(value):
        align(4); at=len(b); raw=value.encode()
        b.extend(struct.pack('<I',len(raw))+raw+b'\0'); return at
    root, rf=table([1,0,1]); link(0,root); struct.pack_into('<I',b,rf[0],3)
    sub=vector([0]); link(rf[2],sub)
    graph,gf=table([1,1,1]); link(sub+4,graph)
    tensors=vector([0,0]); link(gf[0],tensors)
    link(gf[1],vector([0])); link(gf[2],vector([1]))
    for i,(name,shape,typ) in enumerate([('image',[1,320,320,3],3),('boxes',[1,25,4],0)]):
        tensor,tf=table([1,1,0,1]); link(tensors+4+4*i,tensor)
        link(tf[0],vector(shape)); b[tf[1]]=typ; link(tf[3],text(name))
    return bytes(b)


class InspectionTest(unittest.TestCase):
    def test_tensor_inventory(self):
        result=inspect_model(fixture())
        self.assertEqual(result['schema_version'],3)
        self.assertEqual(result['inputs'][0]['shape'],[1,320,320,3])
        self.assertEqual(result['inputs'][0]['type_code'],3)
        self.assertEqual(result['outputs'][0]['name'],'boxes')
        self.assertEqual(result['outputs'][0]['type_code'],0)
        self.assertFalse(result['tensor_contract_verified'])
        self.assertFalse(result['runtime_authorized'])

    def test_reject_corrupt_offsets_and_truncation(self):
        good=fixture()
        for data in [good[:8],good[:-2],b'\xff'*4+good[4:],good[:4]+b'NOPE'+good[8:]]:
            with self.subTest(data=len(data)), self.assertRaises(ValueError):
                inspect_model(data)

    def test_vtable_and_vector_bounds(self):
        good=bytearray(fixture()); root=struct.unpack_from('<I',good,0)[0]
        struct.pack_into('<i',good,root,0)
        with self.assertRaises(ValueError): inspect_model(bytes(good))
        good=bytearray(fixture()); subfield=root+12
        sub=subfield+struct.unpack_from('<I',good,subfield)[0]
        struct.pack_into('<I',good,sub,0xffffffff)
        with self.assertRaises(ValueError): inspect_model(bytes(good))


if __name__=='__main__': unittest.main()
