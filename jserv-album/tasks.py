import shutil
import sys
from types import LambdaType
from typing import cast
from pathlib import Path
from invoke import task, Context
import os
import re

# PyInsertall uses what ever packages in the user's venv, not isolated one like the build module.
from anson.io.odysz.common import requir_pkg, mvn  # mvn: anson.py3 0.6.9+
_tasks = {a.replace('_', '-') for a in sys.argv[1:] if not a.startswith('-')}

# Tasks that don't need the build environment, e.g. github-head, gh-release.
_independent = bool(_tasks & {'github-head', 'gh-release'})

# install-py-local is the task that installs / upgrades these packages, so don't require them before it runs.
if 'install-py-local' not in _tasks:
    requir_pkg("anson.py3", "0.6.14")
    requir_pkg("semantics.py3", "0.6.28")

if 'install-py-local' not in _tasks and not _independent:
    requir_pkg("anclient.py3", "0.2.8")
    requir_pkg("build")               # by synode.py
    requir_pkg("pyinstaller")         # by synode.py
    requir_pkg("jre-mirror", "0.1.2") # by synode.py
    requir_pkg("pillow", "10.0.0")    # by synode.py
    requir_pkg("qrcode")              # by synode.py
    requir_pkg("psutil")              # by synode.py
    requir_pkg("prompt-toolkit", "3.0.52")      # by synode.py
    requir_pkg("pyside6", ["6.6.0", "6.8.2.1"]) # by synode.py

# install-maven-local is the task that installs these jars, so don't require them before it runs.
if 'install-maven-local' not in _tasks and not _independent:
    mvn.requir_installed("io.github.odys-z:antson", "[1.2.1,)")
    mvn.requir_installed("io.github.odys-z:anclient.java", "[0.5.25,)")
    mvn.requir_installed("io.github.odys-z:semantic.jserv", "[1.6.1,)")
    mvn.requir_installed("io.github.odys-z:docsync.jserv", "[0.3.6,)")
    mvn.requir_installed("io.github.odys-z:doctree.jserv", "[0.1.7,)")  # semantic-doc, not published yet
    mvn.requir_installed("io.github.odys-z:html-web", "[0.2.3,)")
    mvn.requir_installed("io.github.odys-z:ws-agent", "[0.2.1,)")

from semanticshare.io.oz.invoke import SynodeTask
from semanticshare.io.oz.syn.pkgresource import PkgResources
from semanticshare.io.oz.srv import WebAssets
from semanticshare.io.oz.jserv.docs.syn.singleton import AppSettings, web_dist as pkg_web_dist, sdoc_template_root

from anson.io.odysz.common import LangExt, Utils
from anson.io.odysz.utils import gzip2
from anson.io.odysz.anson import Anson

version_pattern = '[0-9\\.]+'

# synode.json
re_market_id     = '\"market_id\"\\s*:\\s*\"[^"]*\"'
re_central_iport = '\"central_iport\"\\s*:\\s*\"[^"]*\"'
re_central_path  = '\"central_path\"\\s*:\\s*\"[^\"]*\"'

re_mirror_path_deprecated = lambda lang_id: '\"{lang}\"\\s*:\\s*{{\\s*\"jre_mirror\"\\s*:\\s*\"[^\"]*\"'.format(lang=lang_id) 
'''
"en": { "jre_mirror": "value to be replaced"}
ISSUE: regex is to be replaced with Anson's deserialize and serialize.
'''
re_mirror_path = lambda lang_id: '\"jre_mirror.{lang}.re\"\\s*:\\s*\"[^\"]*\"'.format(lang=lang_id) 

# settings.json
re_central_pswd  = '\"centralPswd\"\\s*:\\s*\"[^\"]*\"'
re_install_key   = '\"installkey\"\\s*:\\s*\"[^\"]*\"'
re_webport       = '\"webport\"\\s*:\\s*[0-9]+'
re_jserv_port    = '\"port\"\\s*:\\s*\\d+'

taskcfg = cast(SynodeTask, None)

# DEV-OPS: NO MARKET INFO IN A DISTRIBUTION PACKAGE (2026-12-02, Portfolio 0.8.4)
# A package is the program only, the same for every market and machine. The first step taken:
# web-dist/private/ (host.json) is never packed (package(), excludes); updateApkRes() is removed; the synode
# creates its host.json at start, writing the shared apk's fixed path (WebsrvLocalExposer.shared_apk,
# shared_apk below). Still packed, to be moved to the installation (a market's registration info):
# WEB-INF/settings.json (regiserv, market_id/name, centralPswd, installkey), registry/dictionary.json
# (org, admin, domain_token), synode.json (lang, jre_mirror), desktop/settings/app-settings.json, and the
# apk's product servers (product.xml). Until then, market info is handled only here, in the main tasks
# (config_market(), register_org(), config_private_files()), never by the other projects' tasks; and
# building supposes the deploy config's central is running (build() registers the org).
# Search DEV-OPS for the places.

# The upgrade picking lists, generated and merged at each upgrade (by Claude): the doc-tree db's
# (semanticshare io.oz.syn.dbpicks.DbPicks), and resource.json's config_picks; their marks in the sources
# are checked by DbPicks.check_marks(), with picking-marks.json. Paths relative to jserv-album.
doctree_picks_src = os.path.join('src', 'main', 'doctree-picks.json')
resource_src = os.path.join('src', 'main', 'resource.json')
picking_marks_src = os.path.join('src', 'main', 'picking-marks.json')

@task
def check_env(c):
    # The active Python binary executing Invoke
    print(f"Python Executable : {sys.executable}")
    
    # Python version details
    print(f"Python Version    : {sys.version.split()[0]}")
    
    # Virtualenv / Environment base path
    print(f"Prefix / Venv Path: {sys.prefix}")

    print(f"SynodeTask Since Tag: {SynodeTask.since}")

    print("To have invoke run in the curent venv, use")
    print("python -m invoke build --deploy=tasks.pm-king.json")


def validate_anclient_deps(c: Context):
    '''
    Before any build step: stop if an @anclient/* installed from the npm registry, in album-web's
    or semantic-doc's node_modules, isn't identical to its source, Anclient/js/* (diff-anclient.py
    --check). Copy unpublished changes of the sources with diff-anclient.py (s a).
    semantic-doc itself is packed and installed into album-web by build(), from its source.
    '''
    web_root = taskcfg.git_prj('album-web')
    sdoc_src = os.path.normpath(os.path.join(taskcfg.git_prj('doctree.jserv'), '..', 'src'))
    for pth, cmd in [
            [os.path.dirname(web_root),
             f'"{sys.executable}" diff-anclient.py {os.path.basename(web_root)} --check -p anreact semantier'],
            [sdoc_src, f'"{sys.executable}" diff-anclient.py --check']]:
        print('*', pth, '&&', cmd)
        with c.cd(pth):
            c.run(cmd)     # raises on a non-zero exit: the task stops


@task
def validate(c: Context, deploy: str = 'tasks.0.8.0.json'):
    '''
    Validate central settings & set JAVA_HOME.
    '''
    print(f'--------------    validate   ------------------')
    global taskcfg
    if taskcfg is None:
        taskcfg = cast(SynodeTask, Anson.from_file(deploy))

    print('taskcfg:', taskcfg.deploy.orgid, taskcfg.version)

    validate_anclient_deps(c)
    # ISSUE central-uid: Synodes log in central as deploy.admin (synusr.uid()), not centralUid.
    # 0.8.0: both must be 'admin'. See ../issues/central-uid-synode-login.md
    if not deploy in ['tasks.0.8.0.json', 'tasks.0.7.8.json', 'tasks.github.json'] and not (taskcfg.deploy.admin == taskcfg.deploy.centralUid == 'admin'):
        bar = '!' * 72
        Utils.warn(f'\n{bar}\n!!  deploy.admin ({taskcfg.deploy.admin}) and deploy.centralUid ({taskcfg.deploy.centralUid})'
                   f" must both be 'admin'.\n"
                   f'!!  Synodes log in central as deploy.admin with central_pswd.\n'
                   f'!!  See ../issues/central-uid-synode-login.md\n{bar}')
        sys.exit(-1)

    if hasattr(taskcfg, 'java_home') and not LangExt.isblank(taskcfg.java_home):
        java_home = taskcfg.java_home
        if java_home == 'JAVA_HOME' or java_home == '$JAVA_HOME' or java_home == '%JAVA_HOME%':
            java_home = os.environ.get('JAVA_HOME', '')
        else:
            java_home = os.path.expanduser(java_home)

        c.config['run']['env']['JAVA_HOME'] = java_home
        c.run('echo $JAVA_HOME')
    else:
        print("Using system environment varialbe JAVA_HOME ...")
        if os.name == 'nt':
            c.run('echo %JAVA_HOME% && echo $JAVA_HOME')
        else:
            c.run('echo $JAVA_HOME')


@task
def create_volume(c: Context):
    for vol, fs in taskcfg.vol_files.items():
        if not os.path.isdir(vol):
            os.mkdir(vol)
        for fn in fs: 
            with open(os.path.join(vol, fn), 'a', encoding='utf-8') as vf:
                print(f'Volume file created: {os.path.join(vol, fn)}')
                vf.close()


def exiftool_win_zip() -> str:
    '''
    The newest ./task-res-exiftool-<ver>_64.zip in jserv-album, packed as bin/exiftool.zip (Windows).
    Any version: synodepy3 prerequisites.install_exiftool_win() takes the zip's exiftool*.exe and exiftool_files.
    '''
    def ver(z: str):
        m = re.match(r'task-res-exiftool-(\d+)\.(\d+)_64\.zip$', os.path.basename(z))
        return (int(m.group(1)), int(m.group(2))) if m else (-1, -1)

    zips = sorted((str(p) for p in Path('.').glob('task-res-exiftool-*_64.zip')), key=ver)
    if not zips or ver(zips[-1])[0] < 0:
        sys.exit('No ./task-res-exiftool-<ver>_64.zip in jserv-album (Windows 64-bit zip from https://exiftool.org).')
    return f'./{zips[-1]}'


def config_market():
    '''
    DEV-OPS: the market info synode.py3 and the package carry, made only here, by the main tasks, of the
    deploy config (tasks.*.json) and the committed templates (*.github.json):
      synode.py/src/synodepy3/synode.json  <- synode.github.json, lang and the languages' jre_mirror;
      synode.py/registry/dictionary.json   <- dictionary.github.json, org, market, default domain, admin.
    synode.py's own tasks (invoke build) only check they are there.
    '''
    from semanticshare.io.oz.anclient.app import UIResources
    from semanticshare.io.oz.syn import SyncUser
    from semanticshare.io.oz.syn.registry import AnRegistry

    # ISSUE central-uid: deploy.admin is written as registry synusers[0], with which Synodes log in central
    # (AppSettings.merge_ip_json2db()). 0.8.0: both must be 'admin'. See ../issues/central-uid-synode-login.md
    if not (taskcfg.deploy.admin == taskcfg.deploy.centralUid == 'admin'):
        Utils.warn(f"**** ERROR **** deploy.admin ({taskcfg.deploy.admin}) and deploy.centralUid "
                   f"({taskcfg.deploy.centralUid}) must both be 'admin'. See ../issues/central-uid-synode-login.md")
        sys.exit(-1)

    # the packaged default the installers offer (synode-cli, setup-gui), which they refuse if not 8 ~ 16 long
    # (synodepy3 prompt.py DomainTokenValidator)
    if not 8 <= LangExt.len(taskcfg.deploy.domain_token) <= 16:
        sys.exit(f'deploy.domain_token must be 8 ~ 16 chars long, as the installers require: {taskcfg.deploy.domain_token!r}')

    synode_py = Path(taskcfg.git_prj('synode.py'))

    synode_ui = cast(UIResources, Anson.from_file(synode_py / 'src' / 'synodepy3' / 'synode.github.json'))
    synode_ui.lang = taskcfg.deploy.lang
    if LangExt.len(taskcfg.deploy.mirror_path) > 0:
        # according to synode_ui, not tasks.json
        for lang, ss in synode_ui.langs.items():
            if lang in taskcfg.deploy.mirror_path:
                inject = taskcfg.deploy.mirror_path[lang]
                ss.update({'jre_mirror': inject})
                print(f'jre_mirror updated: [{lang}: {inject}]')
            else:
                print(f'**** WARING **** : {lang}.jre_mirror is not configured in tasks.json. value: {ss.get("jre_mirror")}')
    synode_ui.toFile(synode_py / 'src' / 'synodepy3' / 'synode.json')

    dom_registry: AnRegistry = cast(AnRegistry, Anson.from_file(synode_py / 'registry' / 'dictionary.github.json'))
    dom_registry.config.org.orgId = taskcfg.deploy.orgid
    dom_registry.config.org.orgType = taskcfg.deploy.market_id
    # The default domain, deploy.domain; blank: the installers select the community's first domain in the central.
    # getattr(): task jsons and semantics.py3 wheels before deploy.domain.
    dom_registry.config.domain = getattr(taskcfg.deploy, 'domain', None) or ''
    dom_registry.synusers = [SyncUser(orgid=taskcfg.deploy.orgid, userId=taskcfg.deploy.admin, pswd=taskcfg.deploy.domain_token)]
    dom_registry.synusers[0].domain = dom_registry.config.domain
    dom_registry.toFile(synode_py / 'registry' / 'dictionary.json')


def register_org():
    '''
    DEV-OPS: register the deploy config's org (deploy.orgid, market deploy.market_id) in its central
    (deploy.central_iport / central_path), logging in as deploy.admin. Building supposes the central is
    running (build(); in the CI, the test central started before, synode-package.yml).
    '''
    # ISSUE org-communitier: to be moved from the Registry tier (regist.serv, a = c/org) to the
    # central's Communitier (community.serv), which creates / updates a_orgs with a verified session.
    # See ../issues/central-org-communitier.md
    from anclient.io.odysz.jclient import SessionClient, OnError
    from semanticshare.io.odysz.semantic.jprotocol import AnsonMsg, MsgCode
    from semanticshare.io.oz.syn.registry import SynodeConfig, RegistReq, Centralport, RegistResp, SynOrg

    regiserv = f'http://{taskcfg.deploy.central_iport}/{taskcfg.deploy.central_path}'

    def registerOrg(client: SessionClient, func_uri: str, market: str, orgid: str):
        org = SynOrg(orgtype=market, orgid=orgid, orgname=orgid)
        req = RegistReq(RegistReq.A.createOrg, market)
        req.Uri(func_uri).dictionary(SynodeConfig(org=org)).as_jserv(regiserv)
        msg = AnsonMsg(Centralport.regist).Body(req).Header(ssinf=client.ssInf)

        onerr = OnError(on_err= lambda c, e, args: sys.exit(e))
        resp = client.commit(msg, onerr)

        if resp is not None:
            print(client.myservRt, resp.code)
            print(f'<{RegistReq.A.registDom}>', resp.toBlock())

        return cast(RegistResp, resp)

    print("***********************************************")
    print(f"* Registering Markt Org {taskcfg.deploy.market_id} : {taskcfg.deploy.orgid}")
    print("* login   :", regiserv)
    # a real login since anclient.py3 0.2.8 (ISSUE central-login, fixed); raises SsException if refused
    ssclient = SessionClient.loginWithUri(servroot=regiserv,
            uri='/sys/tasks', uid=taskcfg.deploy.admin, pswdPlain=taskcfg.deploy.central_pswd)

    print("* register:", regiserv)
    resp = registerOrg(client=ssclient, func_uri='/sys/tasks',
                       market=taskcfg.deploy.market_id, orgid=taskcfg.deploy.orgid)
    if resp.code != MsgCode.ok:
        print('*', resp.msg())
        sys.exit(f'Cannot create / update org {taskcfg.deploy.orgid} in market {taskcfg.deploy.market_id}')
    print('* OK!')
    print('*', resp.msg())
    print("* TODO - to further simplify configuration, let's setup the default domain.")
    print("***********************************************")


@task
def register(c: Context, deploy: str = 'tasks.json'):
    '''
    Register the deploy config's org in its central (register_org()), the central running.

        invoke register --deploy=<task json>
    '''
    global taskcfg
    taskcfg = cast(SynodeTask, Anson.from_file(deploy))
    register_org()


shared_apk = 'res-vol/portfolio.apk'
'''
The apk a synode shares, relative to web-dist, the same as io.oz.syntier.serv.WebsrvLocalExposer.shared_apk.
DEV-OPS: a fixed path, so no host.json is packed for the apk link.
'''


def android_on(android: bool = False) -> bool:
    '''
    Whether the apk (album-android) is built, packed and pushed: the task json's build_android (default
    false), or --android of the task, which turns it on for this run (taskcfg is loaded).
    '''
    if android:
        taskcfg.build_android = True
    return taskcfg.build_android


def android_ignored(what: str):
    print(f'[android] ignored: {what} (enable with --android, or "build_android": true in the task json)')


def config_private_files(android: bool = False):
    '''
    [Temp solution: Violate dev-op] Create missing file for ci-test as some files can have sensitive info.
    DEV-OPS: product.xml (the apk's product servers) is still compiled into the apk.
    '''
    if not android:
        android_ignored('product.xml')
        return

    jserv = f'http://127.0.0.1:{taskcfg.deploy.jserv_port}/jserv-album'
    landing = f'http://127.0.0.1:{taskcfg.deploy.web_port}'

    android = Path(taskcfg.git_prj('album-android')) / 'app'
    product_xml = android / 'src' / 'main' / 'res' / 'values' / 'product.xml'
    if not product_xml.exists():
        xml = (android / 'product.github.xml').read_text(encoding='utf-8')
        xml = re.sub(r'http://127\.0\.0\.1:\d+/jserv-album', jserv, xml)
        xml = re.sub(r'(name="product_landing"[^>]*>)[^<]*', rf'\g<1>{landing}', xml)
        product_xml.write_text(xml, encoding='utf-8')
        print(f'Created {product_xml} of product.github.xml, jserv {jserv}, landing {landing}')


@task
def config(c: Context, deploy: str = 'tasks.json', android: bool = False):
    validate(c, deploy)
    android = android_on(android)

    print(f'--------------    configuration   ------------------')
    print(f'-- synode version: {taskcfg.version} --'),

    version_file = 'pom.xml'
    Utils.update_patterns(version_file, {
        f'<!-- auto update token TASKS.PY/CONFIG --><version>{version_pattern}</version>':
        f'<!-- auto update token TASKS.PY/CONFIG --><version>{taskcfg.version}</version>',
    })

    # winsrv install bats: the packed bats carry the jar versions (stamped here, at build time), so an
    # unpacked package, also an upgrade's unpack over an installation, has the bats of its own jars.
    # Installing doesn't stamp them any more (synodepy3 winsrv.py). The bats' BEGIN line says so, which the
    # closed tests check as the mark of a package built since (.github/closed-test, closed_test.py packed-bats).
    winsrv = Path(taskcfg.git_prj('synode.py')) / 'winsrv'
    Utils.update_patterns(winsrv / 'install-jserv-w.bat', {
        f'@set jar_ver={version_pattern}': f'@set jar_ver={taskcfg.version}'})
    Utils.update_patterns(winsrv / 'install-html-w.bat', {
        f'@set jar_ver={version_pattern}': f'@set jar_ver={taskcfg.html_jar_v}'})

    # apk
    if android:
        version_file = taskcfg.git_prj('album-android', 'build.gradle')
        Utils.update_patterns(version_file, {
            f"app_ver = '{version_pattern}'": f"app_ver = '{taskcfg.apk_ver}'"
        })
    else:
        android_ignored('build.gradle app_ver')

    synode_settings: AppSettings = cast(AppSettings, Anson.from_file(
        Path(taskcfg.web_inf_dir) / 'settings.github.json'))
    synode_settings.regiserv = f'http://{taskcfg.deploy.central_iport}/{taskcfg.deploy.central_path}'
    synode_settings.jservs = {}
    # In 0.8.0, market_id is also configured in settings.json for client Apps.
    synode_settings.market_id = taskcfg.deploy.market_id
    synode_settings.market_name = taskcfg.deploy.market
    synode_settings.jserv_utc = '1911-10-10'
    synode_settings.centralPswd = taskcfg.deploy.central_pswd
    synode_settings.webport = taskcfg.deploy.web_port
    synode_settings.port = taskcfg.deploy.jserv_port
    synode_settings.rootkey = ''
    synode_settings.installkey = taskcfg.deploy.root_key
    synode_settings.toFile(Path(taskcfg.web_inf_dir) / 'settings.json')

    # files of the clients not committed (market info), made of their committed templates if missing
    # (e.g. in the CI), with this deploy config's ports; a machine's own files are kept
    config_private_files(android)

    # DEV-OPS: the market info of synode.py3 and the package, made only here
    config_market()

    # ipc-agent.jar
    version_file = 'pom.xml'
    Utils.update_patterns(version_file, {
        f'<!-- auto update token TASKS.PY/CONFIG --><version>{version_pattern}</version>':
            f'<!-- auto update token TASKS.PY/CONFIG --><version>{taskcfg.version}</version>',
    })


@task
def clean(c: Context):
    if not os.path.exists(taskcfg.package_dir):
        os.makedirs(taskcfg.package_dir, exist_ok=True)

    for item in os.listdir(taskcfg.package_dir):
        item_path = os.path.join(taskcfg.package_dir, item)
        print('cleaning', item_path, taskcfg.zip_name())
        if item_path == taskcfg.zip_name():
            if os.path.isfile(item_path):
                os.unlink(item_path)
            elif os.path.isdir(item_path):
                shutil.rmtree(item_path)


@task
def install_maven_local(c: Context, deploy: str='tasks.closed-test.json', gpg: str = None, ci_test: bool = False):
    '''
    Install jserv-album's depending jars locally.

    [INFO] --------------------< io.github.odys-z:jserv-album >--------------------
    [INFO] io.github.odys-z:jserv-album:jar:0.8.0
    [INFO] +- io.github.odys-z:docsync.jserv:jar:0.3.3:compile
    [INFO] |  +- io.github.odys-z:semantic.DA:jar:1.5.24:compile
    [INFO] |  |  +- io.github.odys-z:semantics.transact:jar:1.5.77:compile
    [INFO] |  |  |  |- io.github.odys-z:antson:jar:1.0.8:compile
    [INFO] |  |- io.github.odys-z:synodict.jclient:jar:0.1.8:compile
    [INFO] +- io.github.odys-z:syndoc-lib:jar:0.5.20:compile
    [INFO] |  |- io.github.odys-z:semantic.jserv:jar:1.5.17:compile
    [INFO] +- io.github.odys-z:albumtier:jar:0.5.4:test              - For Android
    [INFO] +- io.github.odys-z:anclient.java:jar:0.5.20:compile
    [INFO] |- io.github.odys-z:synodict.central:jar:0.1.8:test       X

    Also install html-service
    :param c:
    :param gpg: gpg-passphrase
    :param ci_test: for the CI tests, inv install-maven-local --ci-test (synode-package.yml):
                    mvn with -Dgpg.skip=true, the jars are not signed and no gpg-passphrase is needed;
                    the registry (registry-jclient, registry-central) is built from the sources, as
                    neither is published (Maven Central has none): docsync.jserv needs synodict.jclient,
                    jserv-album's tests synodict.central. Without --ci-test, the central is not built: a
                    developer machine has a central of its own (its jar in ~/.m2, from building
                    Semantic-Network), and the closed tests still run the central of a fixed release
    :return: None
    '''

    if not ci_test and LangExt.isblank(gpg):
        Utils.warn("gpg-passphrase is blank!")
        sys.exit(-1)
    
    validate(c, deploy=deploy)

    pom_locations = [
        taskcfg.git_prj('antson', 'antson.java'),
        taskcfg.git_prj('semantic-transact'),
        taskcfg.git_prj('semantic-DA'),
        taskcfg.git_prj('semantic-jserv'),
        taskcfg.git_prj('jserv-album-lib'),
        taskcfg.git_prj('anclient.jserv'),
        taskcfg.git_prj('registry-jclient'),
        *([taskcfg.git_prj('registry-central')] if ci_test else []),
        taskcfg.git_prj('docsync.jserv'),
        taskcfg.git_prj('doctree.jserv'),
        taskcfg.git_prj('album-android', 'albumtier'),

        taskcfg.git_prj('html-service'),
        taskcfg.git_prj('album-wsagent')
    ]

    print('----------  Install Local Maven ---------')
    for pth in pom_locations:
        mvn = 'mvn clean install -Dgpg.skip=true -DskipTests' if ci_test else \
              f'mvn clean install -Dgpg.passphrase={gpg} -DskipTests'
        print('****************************************************************************')
        print('*', pth, ":", mvn)
        print('****************************************************************************')
        ret = c.run(f'cd {pth} && {mvn}')
        print('OK:', ret.ok, ret.stderr)

    c.run('mvn clean dependency:tree | grep io.github.odys-z')


@task
def install_py_local(c: Context, venv_build: str = None, deploy: str = 'tasks.closed-test.json'):
    '''
    Install python packages locally in the target venv.

    To make sure everything is re-built locally,

    :: bash
        inv install-py-local --venv-build=.venv391
    ..

    To install the latest wheel in dist/ without re-building, ignore the venv_build parameter:
    
    :: bash
        inv install-py-local
    ..

    :param c: Context object
    :param venv_build: optional venv path for building wheel packages (e.g., ".venv391").
                        If None (default), skipping build and directly installing the latest wheel in dist/
    :param deploy: task json, for the source projects' paths (github, gitprjs)
    '''
    # Debug Note: semantics.py3 (SynodeTask) is one of the packages upgraded here, and the installed
    # one may have no SynodeTask.github / gitprjs / resolve_gitprjs() yet. Read the 2 fields with json,
    # not Anson, and resolve "link-json" here, the same as semanticshare.io.oz.invoke.resolve_gitprjs().
    import json

    def load_gitprjs(jsonpath: str, linking: tuple = ()) -> tuple:
        jsonpath = os.path.abspath(jsonpath)
        if jsonpath in linking:
            Utils.warn('Circular gitprjs[link-json]: {}', ' -> '.join(linking + (jsonpath,)))
            sys.exit(-1)
        with open(jsonpath, 'r', encoding='utf-8') as jf:
            js = json.load(jf)
        prjs = js.get('gitprjs', {})
        resolved = {}
        if 'link-json' in prjs:
            resolved.update(load_gitprjs(os.path.join(os.path.dirname(jsonpath), prjs['link-json']),
                                         linking + (jsonpath,))[1])
        resolved.update({k: v for k, v in prjs.items() if k != 'link-json' and not k.lstrip().startswith('//')})
        return js.get('github', '../..'), resolved

    github, gitprjs = load_gitprjs(deploy)

    def git(prj: str, *subpaths: str) -> str:
        if prj not in gitprjs:
            Utils.warn('Source project "{}" is not configured in {}/gitprjs: {}', prj, deploy, gitprjs)
            sys.exit(-1)
        return os.path.join(gitprjs[prj].replace('{github}', github), *subpaths)

    import subprocess

    def get_venv_python(venv_name: str) -> str:
        """Returns absolute path to python executable inside target venv (cross-platform)."""
        venv_path = Path(venv_name).resolve()
        python_bin = venv_path / ("Scripts/python.exe" if os.name == "nt" else "bin/python")
        return str(python_bin) if python_bin.exists() else sys.executable

    py_exec = get_venv_python(venv_build) if venv_build else sys.executable
    orig_cwd = Path.cwd()

    def run_cmd(cmd: list[str], check: bool = True) -> None:
        print(f"==> Running: {' '.join(cmd)}")
        subprocess.run(cmd, check=check)

    printings = []

    def install_pkg(dst_pth: Path, pkg_name: str) -> None:
        abs_dst = dst_pth.resolve()
        try:
            os.chdir(abs_dst)
            print(f"\nWorking directory: {abs_dst}")

            if venv_build is not None:
                # 1. Clean old build artifacts
                run_cmd([py_exec, "-c",
                        "import shutil, glob; [shutil.rmtree(p, ignore_errors=True) for p in ['dist', 'build'] + glob.glob('*.egg-info')]"
                ])

                # 2. Build the wheel
                run_cmd([py_exec, "-m", "build"])

            # 3. Uninstall previous version
            run_cmd([py_exec, "-m", "pip", "uninstall", "-y", pkg_name], check=False)

            # 4. Locate newest wheel file
            wheels = sorted(Path("dist").glob("*.whl"), key=os.path.getmtime, reverse=True)
            if not wheels:
                print(f"Error: No wheel file found in {abs_dst / 'dist'}", file=sys.stderr)
                sys.exit(1)

            latest_wheel = wheels[0]

            # 5. Install newest wheel
            run_cmd([py_exec, "-m", "pip", "install", str(latest_wheel)])
            # print(f"==> Installed: {latest_wheel}")
            printings.append(f"==> Installed: {latest_wheel}")

        finally:
            os.chdir(orig_cwd)

    packages = [
        (Path(git('antson', 'py3')), "anson.py3"),
        (Path(git('antson', 'semantics.py3')), "semantics.py3"),
        (Path(git('JRE-Mirror')), "jre-mirror"),
        (Path(git('anclient.py3')), "anclient.py3"),
    ]

    print('----------  Install Local Python Packages  ---------')
    for p, n in packages:
        install_pkg(p, n)

    for p in printings:
        print(p)


@task
def build(c: Context, deploy: str = 'tasks.json', android: bool = False):
    '''
    Build with build commands.
    - desktop app
    invoke shallo-pack, replace att-setings.json with invoke pack-settings, wsport = ...
    :param c: context
    :param android: also build the apk (album-android), disabled by default
    '''
    global taskcfg

    if not os.path.exists(deploy):
        Utils.warn(f"[ERROR] Configure file for deploying doesn't exist: {deploy}")
        return

    if taskcfg is None:
        taskcfg = cast(SynodeTask, Anson.from_file(deploy))
    android = android_on(android)
    config(c, deploy, android=android)

    # DEV-OPS: the org registered in the deploy config's central, which building supposes is running
    register_org()

    absdeploy = Path(deploy).absolute()
    web_root = taskcfg.git_prj('album-web')
    web_dist = Path(web_root) / pkg_web_dist
    desktop = taskcfg.git_prj('album-desktop')
    wsagent = taskcfg.git_prj('album-wsagent')
    synode_py = taskcfg.git_prj('synode.py')
    # semantic-doc/src, the doc-tree editor's source, beside doctree.jserv
    sdoc_src = os.path.normpath(os.path.join(taskcfg.git_prj('doctree.jserv'), '..', 'src'))

    def cmd_build_synodepy3() -> str:
        """
        Get the command to build the synode.py3 package.
        input:
            web_ver: for web srv id
        Returns:
            str: The command to build the package.
        """
        print(f'Building synode.py3 {taskcfg.synodepy3_ver()} (Portfolio {taskcfg.version}), web-dist {taskcfg.web_ver}, html-service.jar {taskcfg.html_jar_v}...')
        cmd = f"invoke build --deploy={absdeploy}"
        return cmd

    def cmd_cp_wsagent_jar() -> None:
        def src_wsagent_jar() -> str:
            '''
            Get ws-agent/target/ws-agent-#.#.#.jar fullpath.
            '''
            global taskcfg
            return os.path.join(wsagent, 'target', f'ws-agent-{taskcfg.ipcagent_ver}.jar')

        def desk_dist_res_dir() -> str:
            global taskcfg
            return os.path.join(desktop, taskcfg.desktop_dist_dir, 'res')

        def desk_res_dir() -> str:
            global taskcfg
            return os.path.join(desktop, 'tests', 'res')

        def cp_only(jar: str, res: str):
            '''
            Copy the jar into res, removing the other versions' ws-agent-*.jar there first: the desktop
            package carries its whole dist/res, and the closed tests stop on two IPC agent jars.
            '''
            # a folder, also when the desktop is not built here (synode-package.yml's placeholder dist/):
            # shutil.copy() into a missing res would write the jar as a file named res
            if os.path.isfile(res):
                os.remove(res)
            os.makedirs(res, exist_ok=True)
            for old in Path(res).glob('ws-agent-*.jar'):
                if old.name != os.path.basename(jar):
                    print('removing', old)
                    old.unlink()
            print(jar, "=>", res)
            shutil.copy(jar, res)

        cp_only(src_wsagent_jar(), desk_res_dir())
        cp_only(src_wsagent_jar(), desk_dist_res_dir())

    buildcmds = [
        [wsagent, 'mvn clean compile package -DskipTests'],
        ['.', f'rm -f {web_dist}/res-vol/portfolio*.apk']
    ]

    if os.name == 'nt':
        buildcmds.extend([
            [desktop, f'invoke shallow-pack --deploy={absdeploy}'],
            ['.', cmd_cp_wsagent_jar],
        ])

    if android:
        buildcmds.extend([
            [taskcfg.git_prj('album-android'), 'gradlew.bat assembleRelease' if os.name == 'nt' else
                                               './gradlew assembleRelease'],  # bash: . is not on PATH
            # the apk the synode shares (its /share page's link and QR code), at a fixed path, which the synode
            # writes into its host.json at start (io.oz.syntier.serv.WebsrvLocalExposer.shared_apk); the
            # release's apk keeps its version in its name (package(), get_apk_name())
            ['.', f'cp -f {taskcfg.get_gradleprj_apk()} {web_dist}/{shared_apk}'],
        ])
    else:
        android_ignored(f'gradlew assembleRelease, {web_dist}/{shared_apk}')

    buildcmds.extend([
        [f'{web_dist}', 'rm -f *.min.js *.min.js.gz *.min.js.map *.min.js.map.gz webpack-assets.json report.html'],
        [sdoc_src, 'npm run pack'],
        [web_root, 'npm run install-semantic-doc'],
        [web_root, 'webpack'],


        #
        ['.', 'mvn clean compile package -DskipTests'],
        [taskcfg.git_prj('html-service'), 'mvn clean compile package'],

        [synode_py, cmd_build_synodepy3],
    ])

    # buildcmds = [
    #     # desktop
    #     # - desktop.ipc-agent
    #     [wsagent, 'mvn clean compile package -DskipTests'],
    #     # - desktop.ext, app-settings.json -> dist; create the desktop setting here is necessary for standalone clients
    #     #   POSIX 0.8.4: no desktop, neither built nor packaged (package() packs it on Windows only)
    #     *([[desktop, f'invoke shallow-pack --deploy={absdeploy}'],
    #        ['.', cmd_cp_wsagent_jar]] # issue: gitprjs['album-wsagent'] cannot be undstand by slint/tasks.py
    #       if os.name == 'nt' else []),

    #     # apk
    #     ['.', f'rm -f {web_dist}/res-vol/portfolio-*.apk'],
    #     # JAVA_HOME is set in validate(). POSIX: not built, a placeholder is touched below
    #     *([[taskcfg.git_prj('album-android'), 'gradlew.bat assembleRelease']] if os.name == 'nt' else []),

    #     ['.', f'cp -f {taskcfg.get_gradleprj_apk()} {web_dist}/res-vol/{taskcfg.get_apk_name()}' \
    #             if os.name == 'nt' else f'touch {web_dist}/res-vol/portfolio-{taskcfg.apk_ver}.apk' ], # TODO build apk in Linux...

    #     # both builds of album-web (webpack.config.js): [name].min.js, [name].prod.min.js, with .gz and .map;
    #     # all the chunks: entries, vendor-*, lazy pages (doctree, story) and webpack's unnamed chunks (_*),
    #     # so a chunk the builds no longer emit is not packed (webpack-assets.json lists the emitted ones)
    #     [f'{web_dist}', 'rm -f *.min.js *.min.js.gz *.min.js.map *.min.js.map.gz webpack-assets.json report.html'],
    #     [sdoc_src, 'npm run pack'],
    #     [web_root, 'npm run install-semantic-doc'],
    #     # [sdoc_src, f'"{sys.executable}" diff-anclient.py --check'],
    #     # [os.path.dirname(web_root), f'"{sys.executable}" diff-anclient.py {os.path.basename(web_root)} --check'],
    #     [web_root, 'webpack'],

    #     [web_dist, updateApkRes],
    #     ['.', f'cat {web_dist}/{taskcfg.host_json}'],

    #     #
    #     ['.', 'mvn clean compile package -DskipTests'],
    #     [taskcfg.git_prj('html-service'), 'mvn clean compile package'],

    #     [synode_py, cmd_build_synodepy3],
    # ]

    print('--------------  build  ------------------')
    for pth, cmd in buildcmds:
        print('****************************************************************************')
        if isinstance(cmd, LambdaType):
            cwd = os.getcwd()
            os.chdir(pth)
            cmd = cmd()
            print('*', pth, '&&', cmd)
            if cmd is not None:
                print(pth, '&&', cmd)
                ret = c.run(f'cd {pth} && {cmd}')
            os.chdir(cwd)
        else:
            print('*', pth, '&&', cmd)
            ret = c.run(f'cd {pth} && {cmd}')
            print('OK:', ret.ok, ret.stderr)
    print('****************************************************************************')
    return False


def pth_packagedir(taskconfig: SynodeTask = None) -> Path:
    global taskcfg
    if taskconfig is None:
        taskconfig = taskcfg

    if taskconfig is None:
        warn("No task configure can be found")
        sys.exit(-1)

    return Path(taskconfig.package_dir) / taskconfig.zip_name()


@task
def package(c: Context, deploy: str = 'tasks.json', android: bool = False):
    """
    Create a ZIP file.
    
    Args:
        c: Invoke Context object for running commands.
        zip: Name of the output ZIP file.
        android: also copy the apk into package_dir, disabled by default
    """
    global  taskcfg
    if taskcfg is None:
        taskcfg = cast(SynodeTask, Anson.from_file(deploy))
    android = android_on(android)

    create_volume(c)

    jre_img = taskcfg.jre_release.split('/')[-1]
    temp_jre_path = f'jre17-temp/{jre_img}'

    # the upgrade picking lists (bin/doctree-picks.json, resource.json's config_picks) and their marks in the sources
    from semanticshare.io.oz.syn.dbpicks import DbPicks
    checked = DbPicks.load(doctree_picks_src).check_marks(
            taskcfg.github, picking_marks_src, PkgResources.load(resource_src).config_picks, strict=True)
    if checked.errors:
        Utils.warn('The picking lists don\'t match the marks in the sources (DbPicks.check_marks(), {}):\n{}',
                   picking_marks_src, '\n'.join(checked.errors))
        sys.exit(-1)

    zip = taskcfg.zip_name()

    html_target = taskcfg.git_prj('html-service', 'target')
    synode_py = taskcfg.git_prj('synode.py')
    desktop = taskcfg.git_prj('album-desktop')

    def gen_readme() -> str:
        """
        Generate the package's README.md from synodepy3/commands_help.py, the same source of synode-cli --help.
        :return: path of the generated README.md, in a temporary folder
        """
        import importlib.util, tempfile
        spec = importlib.util.spec_from_file_location('commands_help', os.path.join(synode_py, 'src', 'synodepy3', 'commands_help.py'))
        commands_help = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(commands_help)
        md = os.path.join(tempfile.mkdtemp(prefix='synode-readme-'), 'README.md')
        with open(md, 'w', encoding='utf-8') as fo:
            fo.write(commands_help.release_readme())
        return md

    readme_md = gen_readme()

    # The package's manifest, bin/resource.json (semanticshare PkgResources): its files are the keys of
    # resources, so they are packed by the same names.
    def gen_resource_json() -> str:
        """
        Update src/main/resource.json, the source of the package's manifest, bin/resource.json: its
        files and versions (the Windows service names are made of) are this build's, of tasks.*.json
        (SynodeTask.pkg_res()). The rest is the file's own: upgrade_from (the installed versions it can
        upgrade) and upgrader (the oldest upgrade tool installing it), written by hand; config_picks (the
        configuration files an upgrade makes of the package's template and the installed values,
        ConfigPicks), generated (by Claude) and merged at each upgrade, checked with their marks above. On upgrade, synodepy3 commands.update_srv() checks upgrader and upgrade_from,
        makes the picked configuration files, compares the installed
        manifest with the new one, and points the services to the changed files.
        :return: path of resource.json
        """
        res = PkgResources.load(resource_src)
        built = taskcfg.pkg_res()
        res.files, res.versions = dict(built.files), dict(built.versions)
        res.toFile(resource_src) # LF, also on Windows (anson.py3 0.6.14)
        return resource_src

    # the doc template packed, see AppSettings.sdocTemplateRoot, sdocTemplateId
    sdoc_template_src = os.path.join('src', 'main', 'webapp', 'sdoc-template-0.8')

    def sdoc_template_id() -> str:
        """
        :return: the id of the template, its manifest.json's "id" (written by semantic-doc/src/make-template.py)
        """
        import json
        with open(os.path.join(sdoc_template_src, 'manifest.json'), encoding='utf-8') as f:
            tid = json.load(f).get('id')
        if not tid:
            raise ValueError(f'{sdoc_template_src}/manifest.json has no "id". Run semantic-doc/src/make-template.py on it.')
        return tid

    resource_json = gen_resource_json()
    manifest = PkgResources.load(resource_json)

    resources = {
        manifest.file('html-web'): f'{html_target}/{taskcfg.htmlweb_jar()}', # clone at github/html-service
        manifest.file('synode'): f'target/{taskcfg.synode_jar()}',
        'bin/resource.json': resource_json,
        # the doc-tree db's picks, read by the synode when it upgrades the db (semantic-doc DoctreeDBUpgrade)
        'bin/doctree-picks.json': doctree_picks_src,

        'WEB-INF': f'{taskcfg.web_inf_dir}/*',

        manifest.file('synode.py'): f'{synode_py}/dist/{taskcfg.synodepy3_whl()}',
        "registry": f"{synode_py}/registry/*",
        "res": f"{synode_py}/src/synodepy3/res/*",

        pkg_web_dist: f'{taskcfg.git_prj("album-web")}/{pkg_web_dist}/*',

        # the doc template made by semantic-doc/src/make-template.py, in its folder named by its id
        f'{sdoc_template_root}/{sdoc_template_id()}': f'{sdoc_template_src}/*',

        'README.md': readme_md,
    }

    if os.name == 'nt':
        # Apache Commons Daemon's Procrun, renamed, which the bats and synodepy3 winsrv.py run: not committed
        # (*.exe), so a checkout has to get them; 1.2.4 so far: amd64/prunsrv.exe, prunmgr.exe
        procrun = [Path(synode_py) / 'winsrv' / e for e in ('portfolio-ia64.exe', 'portfolio-mgr.exe')]
        if missing := [str(e) for e in procrun if not e.is_file()]:
            sys.exit(f'Missing Procrun in synode.py/winsrv, the Windows services can\'t be installed without: {missing}\n'
                     'From https://archive.apache.org/dist/commons/daemon/binaries/windows/commons-daemon-1.2.4-bin-windows.zip:\n'
                     'amd64/prunsrv.exe -> portfolio-ia64.exe, prunmgr.exe -> portfolio-mgr.exe')

    if os.name == 'nt': resources.update({
        # the Windows services' bats and Procrun (synodepy3 winsrv.py), Windows packages only: on Linux the
        # systemd units are generated at install (synodepy3 linunits.py)
        'winsrv': f'{synode_py}/winsrv/*',
        # called by winsrv/install-jserv-w.bat and install-html-w.bat; html-service's own, not committed in
        # synode.py/winsrv (once links made with mklink, which a checkout doesn't have)
        **{f'winsrv/{b}': os.path.join(taskcfg.git_prj('html-service'), 'src', 'test', b)
           for b in ('install-html-srv.bat', 'uninstall-html-srv.bat')},
        'bin/exiftool.zip': exiftool_win_zip(), # https://exiftool.org/index.html
        temp_jre_path: taskcfg.check_local_resource(taskcfg.jre_release),
        'desktop': f'{os.path.join(desktop, taskcfg.desktop_dist_dir, "*")}',
        # one-dir bundle, synode.py/synode-setup.spec; the exes must stay next to _internal/
        'setup-gui.exe': f'{synode_py}/dist/synode-setup/setup-gui.exe',
        'setup-cli.exe': f'{synode_py}/dist/synode-setup/setup-cli.exe',
        'uninstall-srv.exe': f'{synode_py}/dist/synode-setup/uninstall-srv.exe',
        '_internal': f'{synode_py}/dist/synode-setup/_internal/*',
        'upgrade.pkg': f'{synode_py}/dist/upgrade.exe',
    })
    else:
        print("[*** TODO *** 0.8.0 POSIX]  desktop [album-gui, ws-agent.jar, settings], requires exiftool, jre-posix")

    def gz_only() -> list[str]:
        """
        The files of album-web packed as their .gz only: the files its webpack builds emit, each with
        a .gz emitted too, by the builds' list, web-dist/webpack-assets.json (webpack.config.js,
        AssetsListPlugin; semanticshare WebAssets). The list is packed with them: html-service unzips
        the files when it starts (io.oz.srv.WebAssetsHandler, of html-service.json's startHandlers),
        so they are not packed twice.
        :return: the files' paths in the package, e.g. web-dist/portfolio.min.js, web-dist/fonts/a.ttf,
                 excluded by gzip2() as paths (anson.py3 0.6.13), not as file names of any resource;
                 empty if there's no list (everything is packed, as before)
        """
        lst = os.path.join(taskcfg.git_prj('album-web'), pkg_web_dist, WebAssets.json)
        if not os.path.isfile(lst):
            Utils.warn(f'[WARNING] {lst} is not found: album-web is packed with both the files and their .gz.')
            return []
        return cast(WebAssets, Anson.from_file(lst)).gz_only(pkg_web_dist)

    # DEV-OPS: web-dist/private/: a machine's own files (host.json, of the synode that runs there), never packed: the
    # package holds no market's or machine's information; the synode writes host.json at its start
    # (io.oz.syntier.serv.WebsrvLocalExposer)
    excludes = ['*.log', 'report.html', '*.github.json', '.gitignore', f'{pkg_web_dist}/private/*', *gz_only(),
                # packed from html-service (resources above), not by winsrv/*, where old mklink links may still be
                'winsrv/install-html-srv.bat', 'winsrv/uninstall-html-srv.bat']

    try:
        print('------------ package resources --------------')
        print(resources)

        err = False

        # Ensure the output directory for the ZIP exists
        output_dir = os.path.dirname(zip) or "."
        if not os.path.exists(output_dir):
            os.makedirs(output_dir)
        
        if os.path.isfile(zip):
            os.remove(zip)

        gzip2(zip, {**resources, **taskcfg.vol_resource}, excludes)
        shutil.rmtree(os.path.dirname(readme_md), ignore_errors=True)

        zip = Utils.move_anyway(zip, pth_packagedir(taskcfg), log=True)

        print('****************************************************************************************************',
             f'* Distribution ZIP file is created successfully: {zip}' if not err else 'Errors while making target (creaded zip file)',
              sep='\n')

        # Also build desktop standalone
        print('****************************************************************************************************')
        if os.name == 'nt': # not POSIX 0.8.0
            c.run(f"cd {desktop} && invoke zip-standalone --deploy={Path(deploy).absolute()}")
            Utils.copy_anyway(taskcfg.get_deskapp_zip(), taskcfg.package_dir, log=True)
        else:
            print("[*** TODO *** 0.8.0]  skip building & packaging desktop-posix")

        if android:
            Utils.copy_anyway(taskcfg.get_gradleprj_apk(), Path(taskcfg.package_dir) / taskcfg.get_apk_name(), log=True)
        else:
            android_ignored(f'{taskcfg.get_apk_name()} into {taskcfg.package_dir}')

        if os.name == 'nt': # Linux: synode.py3 from PyPI
            Utils.copy_anyway(f'{synode_py}/dist/upgrade.exe', taskcfg.get_upgrader(), log=True)
        print('****************************************************************************************************')

    except Exception as e:
        print(f"Error creating ZIP file: {str(e)}", file=sys.stderr)
        raise


@task
def run_scps(c: Context, deploy:str = 'task.json', android: bool = False):
    '''
    Run taskcfg.deploy_cmds and taskcfg.deploy_scps.
    :param c:
    :param deploy: default is 'task.json', where the scp commands are configured.
    :param android: also push the apk, see android_on()
    '''
    print('--------------   run-scps  ------------------')
    global taskcfg
    if taskcfg is None:
        taskcfg = cast(SynodeTask, Anson.from_file(deploy))

    if taskcfg.deploy_scps:
        requir_pkg('paramiko')
        requir_pkg('scp')

    ok, err = taskcfg.run_deploycmds(c)
    print(f"Run deploy_cmds, ok: {ok}, error: {err}")

    # the apk is listed only if build_android (SynodeTask.dist_assets())
    if not android_on(android):
        android_ignored(f'scp {taskcfg.get_apk_name()}')
    assets = taskcfg.dist_assets()

    for asset in assets:
        taskcfg.run_deployscps(str(asset))

    print('', sep='\n')
    print(f"Run deploy_scps, {len(assets)} packages copied.")


@task
def make(c: Context, deploy: str = 'tasks.json', gpg: str = None, android: bool = False):
    '''
    call build & package (no post-scp of deploy).
    This task is for separating python 3.9 for build & packaging;
    and from python 3.10 (3.9.1?) and above for scp command in cfg.deploy_scps.
    '''
    if gpg is not None:
        install_maven_local(c, gpg=gpg)

    global taskcfg
    taskcfg = cast(SynodeTask, Anson.from_file(deploy))
    clean(c)
    build(c, deploy=deploy, android=android)
    package(c, deploy=deploy, android=android)


@task
def deploy(c: Context, deploy: str = 'tasks.json', gpg: str = None, android: bool = False):
    make(c, deploy=deploy, gpg=gpg, android=android)
    run_scps(c, deploy=deploy, android=android)
    print(f'Deployed: {deploy}, central task: {taskcfg.git_prj("registry-central")} ...')


@task
def github_head(c: Context, deploy: str = 'tasks.closed-test.json'):
    '''
    Report all source projects' (gitprjs) git head commit id and branch name,
    and update {github}/source.tree, the git-tracked files of all repositories in github.
    Independent of the build environment (no validate, JAVA_HOME, maven or npm checks).

    :: bash
        inv github-head --deploy=tasks.0.8.0.json
    ..

    :param c: Context
    :param deploy: task json, where github & gitprjs are configured
    '''
    import subprocess

    # not listed in source.tree: a repository folder, or a path relative to github
    ignores = ['vcpkg', 'odys-z.github.io', 'Ever-connecting/connects/docs', 'semantics-jserv/docs']

    cfg = cast(SynodeTask, Anson.from_file(deploy))
    print(f'--------------   github heads: {Path(cfg.github).resolve()}   ------------------')

    def git(pth: str, *args: str) -> str:
        r = subprocess.run(['git', '-C', pth, *args], capture_output=True, text=True)
        return r.stdout.strip() if r.returncode == 0 else None

    # projects in the same repository are reported once, e.g. synode.py & semantic-jserv
    repos, errs = {}, []
    for prj in cfg.prjs():
        pth = cfg.git_prj(prj)
        if not os.path.isdir(pth):
            errs.append((prj, '[not found]', pth))
            continue
        top = git(pth, 'rev-parse', '--show-toplevel')
        if top is None:
            errs.append((prj, '[not a git repo]', pth))
            continue
        if top not in repos:
            branch = git(top, 'rev-parse', '--abbrev-ref', 'HEAD')
            repos[top] = {'branch': '(detached)' if branch == 'HEAD' else branch,
                          'commit': git(top, 'rev-parse', 'HEAD'), 'prjs': []}
        repos[top]['prjs'].append(prj)

    rows = [(os.path.basename(top), r['branch'], r['commit'], ', '.join(r['prjs'])) for top, r in repos.items()]
    w0 = max([len('repository')] + [len(r[0]) for r in rows])
    w1 = max([len('branch')] + [len(r[1]) for r in rows])
    print(f'{"repository":<{w0}}  {"branch":<{w1}}  {"commit":<40}  projects')
    for repo, branch, commit, prjs in rows:
        print(f'{repo:<{w0}}  {branch:<{w1}}  {commit:<40}  {prjs}')

    for prj, err, pth in errs:
        print(f'{err} {prj}: {pth}')

    write_source_tree(cfg.github, ignores)


@task
def github_release(c: Context, deploy: str = 'tasks.json', dry_run: bool = False, no_proxy: bool = True):
    '''
    Upload the built packages (SynodeTask.dist_assets()) to the GitHub release configured in the
    task json's github_release (none configured: not uploaded), with gh (GitHub CLI).
    Run after make / package. Independent of the build environment.

    :: bash
        inv gh-release --deploy=tasks.pm-king.json --dry-run
        inv gh-release --deploy=tasks.pm-king.json
        inv gh-release --deploy=tasks.pm-king.json --no-proxy
    ..

    The proxy is the first configured of "https_proxy" in ~/.tasksrc.json, $HTTPS_PROXY,
    git config https.proxy / http.proxy (SynodeTask.gh_proxy()).

    :param c: Context
    :param deploy: task json
    :param dry_run: only print the release and what would be uploaded
    :param no_proxy: connect directly, not using any proxy
    '''
    cfg = cast(SynodeTask, Anson.from_file(deploy))
    if cfg.gh_upload(dry_run=dry_run, no_proxy=no_proxy) != 0:
        sys.exit(-1)
    if not dry_run:
        print_ci_tests(cfg.github_release.repo, cfg.github_release.tag)


def print_ci_tests(repo: str, tag: str):
    '''
    Print the gh commands to run the CI tests of release packages: the workflows in this repository's
    .github/workflows started by workflow_dispatch, with a release_tag or upgrade_tag input.
    :param repo: where the packages are uploaded, github_release.repo
    :param tag: github_release.tag; blank: the tests' default, the newest packages in any release
    '''
    import re
    import subprocess

    def git(*args: str) -> str:
        r = subprocess.run(['git', *args], capture_output=True, text=True)
        return r.stdout.strip() if r.returncode == 0 else ''

    top = git('rev-parse', '--show-toplevel')
    branch = git('rev-parse', '--abbrev-ref', 'HEAD')
    workflows = sorted(Path(top, '.github', 'workflows').glob('*.yml')) if top else []

    cmds = []
    for wf in workflows:
        yml = wf.read_text(encoding='utf-8')
        if 'workflow_dispatch' not in yml:
            continue
        has = lambda name: re.search(rf'^\s+{name}\s*:', yml, re.MULTILINE) is not None
        ref = f' --ref {branch}' if branch and branch != 'HEAD' else ''
        if has('upgrade_tag'):
            cmds.append(f'gh workflow run {wf.name} -R {repo}{ref}'
                        f'{f" -f upgrade_tag={tag}" if tag else ""} -f release_tag=<the release to install first>')
        elif has('release_tag'):
            cmds.append(f'gh workflow run {wf.name} -R {repo}{ref}{f" -f release_tag={tag}" if tag else ""}')

    if cmds:
        print('Run the CI tests on the uploaded packages:', *cmds, sep='\n    ')


def write_source_tree(github: str, ignores: list) -> Path:
    '''
    Write {github}/source.tree, git-tracked files of every repository in github, except ignores.
    An ignore without '/' is a repository folder, e.g. 'vcpkg'; with '/', a folder or file path
    relative to github, e.g. 'Ever-connecting/connects/docs'.
    Format (also in the file's header):
        # <repo>  <branch>  <commit>     starts a repository
        <dir>/                           a folder relative to the repository, './' for the root
          <file>                         files in the folder above
    :return: path of source.tree
    '''
    import subprocess
    from datetime import date

    def git(pth: Path, *args: str) -> str:
        r = subprocess.run(['git', '-C', str(pth), *args], capture_output=True)
        return r.stdout.decode('utf-8', errors='replace') if r.returncode == 0 else None

    root = Path(github)
    lines = [f'# github sources, {date.today().isoformat()}. Git-tracked files only.',
             "# Format: '# <repo> <branch> <commit>' starts a repo; '<dir>/' is a folder (relative to the repo,",
             "#         './' = repo root); the indented names below it are that folder's files."]

    prefixes = tuple(ig.strip('/') + '/' for ig in ignores if '/' in ig.strip('/'))

    def ignored(repo: str, f: str) -> bool:
        rel = f'{repo}/{f}'
        return rel.startswith(prefixes) or (rel + '/').startswith(prefixes)

    for d in sorted(p for p in root.iterdir() if p.is_dir() and p.name not in ignores):
        files = git(d, 'ls-files', '-z')
        if files is None:
            continue    # not a git repository
        branch = git(d, 'rev-parse', '--abbrev-ref', 'HEAD').strip()
        commit = git(d, 'rev-parse', '--short', 'HEAD').strip()
        lines += ['', f'# {d.name}  {branch}  {commit}']

        last = None
        for folder, name in sorted((f.rpartition('/')[0] + '/' if '/' in f else './', f.rpartition('/')[2])
                                   for f in files.split('\0') if f and not ignored(d.name, f)):
            if folder != last:
                lines.append(folder)
                last = folder
            lines.append(f'  {name}')

    tree = root / 'source.tree'
    with open(tree, 'w', encoding='utf-8', newline='\n') as fo:
        fo.write('\n'.join(lines) + '\n')
    print(f'Source tree updated: {tree.resolve()}, ignored: {ignores}')
    return tree


@task
def pause(c: Context):
    input('Press Enter to continue...')


@task(post=[config, pause, run_scps])
def config_post(c: Context, deploy: str = 'tasks.json'):
    print(f'Testing : {deploy}')
    global taskcfg
    taskcfg = cast(SynodeTask, Anson.from_file(deploy))


@task(post=[clean])
def test_clean(c: Context, deploy: str = 'tasks.json'):
    print(f'Testing : {deploy}')
    global taskcfg
    taskcfg = cast(SynodeTask, Anson.from_file(deploy))


@task
def help(c: Context):
    """
    Print a succinct RST-style usage memo for every task in this file.
    
    :param c: Invoke context.
    :return: None
    """
    import inspect
    from invoke import Collection

    ns = Collection.from_module(sys.modules[__name__])

    for name in sorted(ns.tasks):
        fn = ns.tasks[name].body
        sig = inspect.signature(fn)
        params = [
            pname if p.default is inspect.Parameter.empty else f'{pname}={p.default!r}'
            for pname, p in sig.parameters.items() if pname != 'c'
        ]
        argstr = ', '.join(params)

        title = f'{name}({argstr})'
        print(title)
        print('=' * len(title))

        doc = inspect.getdoc(fn)
        print(doc if doc else '    (undocumented)')
        print()


if __name__ == '__main__':
    from invoke import Program
    Program(namespace=globals()).run()
