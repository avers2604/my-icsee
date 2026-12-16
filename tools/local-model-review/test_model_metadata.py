import io
import struct
import unittest
import zipfile
from model_metadata import describe_metadata, associated_labels, inspect_graph


class Builder:
    def __init__(self, magic):
        self.b = bytearray(b'\0'*4 + magic)

    def align(self):
        self.b.extend(b'\0' * (-len(self.b) % 4))

    def table(self, fields):
        self.align(); vt = len(self.b)
        self.b.extend(struct.pack('<HH', 4+2*len(fields), 4+4*len(fields)))
        self.b.extend(struct.pack('<'+'H'*len(fields), *[4+4*i if v else 0 for i,v in enumerate(fields)]))
        self.align(); obj = len(self.b)
        self.b.extend(struct.pack('<i', obj-vt) + b'\0'*(4*len(fields)))
        return obj, [obj+4+4*i for i in range(len(fields))]

    def vector(self, values):
        self.align(); at = len(self.b)
        self.b.extend(struct.pack('<I', len(values)))
        self.b.extend(struct.pack('<'+'i'*len(values), *values))
        return at

    def raw(self, data, string=False):
        self.align(); at = len(self.b)
        self.b.extend(struct.pack('<I', len(data))+data+(b'\0' if string else b''))
        return at

    def link(self, at, dest):
        struct.pack_into('<I', self.b, at, dest-at)


def metadata():
    b = Builder(b'M001')
    root, rf = b.table([1,0,0,1,1,1]); b.link(0,root)
    b.link(rf[0], b.raw(b'fixture', True))
    b.link(rf[4], b.raw(b'author', True))
    b.link(rf[5], b.raw(b'test declaration', True))
    graphs = b.vector([0]); b.link(rf[3],graphs)
    graph,gf = b.table([0,0,0,1]); b.link(graphs+4,graph)
    outputs = b.vector([0]); b.link(gf[3],outputs)
    tensor,tf = b.table([1,0,0,1,0,0,1]); b.link(outputs+4,tensor)
    b.link(tf[0],b.raw(b'category',True))
    content,cf = b.table([1,1]); b.link(tf[3],content); b.b[cf[0]]=3
    prop,pf = b.table([1,1]); b.link(cf[1],prop); b.b[pf[1]]=1
    b.link(pf[0], b.vector([1,0,3,2]))
    files = b.vector([0]); b.link(tf[6],files)
    file,ff = b.table([1,0,1]); b.link(files+4,file)
    b.link(ff[0],b.raw(b'labels.txt',True)); b.b[ff[2]]=3
    return bytes(b.b)


def model():
    b = Builder(b'TFL3')
    root,rf=b.table([1,1,1,0,1,0,1]); b.link(0,root); b.b[rf[0]]=3
    codes=b.vector([0]); b.link(rf[1],codes)
    code,cf=b.table([1,1]); b.link(codes+4,code); b.b[cf[0]]=32
    b.link(cf[1],b.raw(b'TFLite_Detection_PostProcess',True))
    graphs=b.vector([0]); b.link(rf[2],graphs)
    graph,gf=b.table([0,0,1,1]); b.link(graphs+4,graph)
    b.link(gf[2],b.vector([12,13,14,15]))
    ops=b.vector([0]); b.link(gf[3],ops)
    op,of=b.table([0,0,1]); b.link(ops+4,op); b.link(of[2],b.vector([12,13,14,15]))
    buffers=b.vector([0]); b.link(rf[4],buffers)
    buf,bf=b.table([1]); b.link(buffers+4,buf); b.link(bf[0],b.raw(metadata()))
    meta=b.vector([0]); b.link(rf[6],meta)
    m,mf=b.table([1]); b.link(meta+4,m); b.link(mf[0],b.raw(b'TFLITE_METADATA',True))
    with zipfile.ZipFile(bio:=io.BytesIO(bytes(b.b)), 'a') as z:
        z.writestr('labels.txt', 'person\n\ncar\n')
    return bio.getvalue()


class MetadataTest(unittest.TestCase):
    def test_declared_metadata(self):
        data=describe_metadata(metadata())
        self.assertEqual(data['license_declaration'], 'test declaration')
        self.assertEqual(data['outputs'][0]['associated_files'][0]['type_code'],3)
        self.assertEqual(data['outputs'][0]['box_properties']['index'],[1,0,3,2])

    def test_labels_preserve_empty_slots(self):
        result=associated_labels(model(), ['labels.txt'])
        self.assertEqual(result['labels.txt']['person_indices'],[0])
        self.assertEqual(result['labels.txt']['line_count'],3)
        with self.assertRaises(ValueError): associated_labels(model(), ['absent.txt'])

    def test_graph_inventory(self):
        report=inspect_graph(model())
        self.assertEqual(report['custom_operators'][0]['output_indices'],[12,13,14,15])
        self.assertEqual(report['custom_operators'][0]['name'],'TFLite_Detection_PostProcess')
        self.assertFalse(report['runtime_authorized'])
        self.assertFalse(report['license_verified'])
        self.assertEqual(report['metadata']['author'],'author')

    def test_bad_metadata_header(self):
        with self.assertRaises(ValueError): describe_metadata(b'12345678')
        with self.assertRaises(ValueError): describe_metadata(metadata()[:8])


if __name__=='__main__': unittest.main()
