'''
Since synode.py3 0.8.7, the upgrader refuses Portfolio 0.8.5 (imported into 0.8.6 instead) and older (upgraded to 0.8.5
first, with the archived 0.8.5 upgrader), see commands.closed_version_error().

working folder: synode.py
'''
import sys
import unittest

sys.path.insert(0, 'src')

from semanticshare.io.oz.syn.pkgresource import PkgResources

from synodepy3.commands import closed_version_error


def res(jar_ver: str) -> PkgResources:
    return PkgResources(versions={'jar_ver': jar_ver})


class ClosedVersionsTest(unittest.TestCase):
    def test_upgradable(self):
        for v in ('0.8.6', '0.8.10', '0.9.0'):
            self.assertIsNone(closed_version_error(res(v)), v)

    def test_importable(self):
        why = closed_version_error(res('0.8.5'))
        self.assertIn('Install Portfolio 0.8.6', why)
        self.assertIn('upgrade the 0.8.6 installation', why)
        self.assertNotIn('archived', why)

    def test_too_old(self):
        for r in (res('0.8.4'), res('0.8.0'), None):
            why = closed_version_error(r)
            self.assertIn('0.8.5 first', why)
            self.assertIn('synode.py3 0.8.6', why)
            self.assertIn('install Portfolio 0.8.6', why)


if __name__ == '__main__':
    unittest.main()
