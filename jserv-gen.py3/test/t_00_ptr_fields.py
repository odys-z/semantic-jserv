'''
Pointer fields, "isptr": "true", for c++ polymorphism (Anson.cmake 0.1.6):
a shared_ptr<T> member, AnsonField.isptr, and create_ptr / register_ptr_conv for every Anson class.
'''
import unittest

from anson.io.odysz.anson import Anson
from semanticshare.io.odysz.reflect import AnsonAst, AnsonBodyAst

from semantier_gen.io.oz.semanticpeer.cpp_generator import is_ptr, class_fields, AnsonLines, MsgLines


docprofile = '''{ "type": "io.odysz.reflect.AnsonAst",
  "dataAnclass": "io.odysz.semantic.tier.docs.DocProfile",
  "baseAnclass": "io.odysz.semantic.jsession.JProfile",
  "fields" : {
    "domain": {"dataAnclass": "string"},
    "device": {"dataAnclass": "io.odysz.semantic.tier.docs.Device"},
    "extra": {"dataAnclass": "io.odysz.semantic.jsession.JProfile", "isptr": "true"}
  },
  "ctorsemantics": []
}'''

sessionresp = '''{ "type": "io.odysz.reflect.AnsonBodyAst",
  "dataAnclass": "io.odysz.semantic.jsession.AnSessionResp",
  "baseAnclass": "io.odysz.semantic.jprotocol.AnsonResp",
  "fields" : {
    "ssInf": {"dataAnclass": "io.odysz.semantics.SessionInf"},
    "profile": {"dataAnclass": "io.odysz.semantic.jsession.JProfile", "isptr": "true"}
  },
  "ctorsemantics": []
}'''


class PtrFieldsTest(unittest.TestCase):

    def test_is_ptr(self):
        self.assertTrue(is_ptr({'dataAnclass': 'X', 'isptr': 'true'}))
        self.assertTrue(is_ptr({'dataAnclass': 'X', 'isptr': True}))
        self.assertFalse(is_ptr({'dataAnclass': 'X', 'isptr': 'false'}))
        self.assertFalse(is_ptr({'dataAnclass': 'X'}))

    def test_anson(self):
        ast = Anson.from_json(docprofile)
        self.assertTrue(isinstance(ast, AnsonAst))

        fields = class_fields({}, ast)
        self.assertIn('    string domain;\n', fields)
        self.assertIn('    Device device;\n', fields)
        self.assertIn('    shared_ptr<JProfile> extra;\n', fields)

        code = ''.join(AnsonLines().cppcode({}, ast, []))
        self.assertIn('{"device", {.dataAnclass="io.odysz.semantic.tier.docs.Device"} },', code)
        self.assertIn('{"extra", {.dataAnclass="io.odysz.semantic.jsession.JProfile", .isptr="true"} },', code)
        self.assertIn('.func<+[](const anson::DocProfile& inst) '
                      '{ return std::make_shared<anson::DocProfile>(inst); }>("create_ptr")', code)
        self.assertIn('register_ptr_conv<anson::DocProfile, JProfile>();', code)

    def test_body(self):
        ast = Anson.from_json(sessionresp)
        self.assertTrue(isinstance(ast, AnsonBodyAst))

        code = ''.join(MsgLines().specialize_req({}, ast, [], 'session-resp.ast.json'))
        self.assertIn('    shared_ptr<JProfile> profile;\n', code)
        self.assertIn('    SessionInf ssInf;\n', code)
        # a body's AST, with "isptr", is loaded from its ast.json at runtime
        self.assertIn('entf.data<&AnSessionResp::profile>("profile");', code)


if __name__ == '__main__':
    unittest.main()
