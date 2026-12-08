from unittest import TestCase

from src.semantier_gen.io.oz.semanticpeer.cpp_generator import c_type


class GenCtorsTest(TestCase):

    def test_ctype_parser(self):
        self.assertEqual('map<string, string>', c_type('map<string, string'))
        self.assertEqual('map<string, vector<string>>', c_type('map<string, list<string'))
        self.assertEqual('vector<vector<string>>', c_type('list<list<string'))

        # fully qualified Anson types: the class name only, key type kept
        self.assertEqual('map<string, DomainSettings>', c_type('map<string, io.oz.anclient.app.DomainSettings'))
        self.assertEqual('map<string, vector<ExpSyncDoc>>', c_type('map<string, list<io.odysz.semantic.tier.docs.ExpSyncDoc'))
        self.assertEqual('vector<ExpSyncDoc>', c_type('list<io.odysz.semantic.tier.docs.ExpSyncDoc'))
        self.assertEqual('DocProfile', c_type('io.odysz.semantic.tier.docs.DocProfile'))
        self.assertEqual('vector<string>', c_type('list<java.lang.String'))

