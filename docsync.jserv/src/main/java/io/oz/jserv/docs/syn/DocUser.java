package io.oz.jserv.docs.syn;

import static io.odysz.common.LangExt.eq;
import static io.odysz.common.LangExt.ifnull;
import static io.odysz.common.LangExt.isblank;
import static io.odysz.semantic.jsession.AnSessionReq.A.registLogin;
import static io.odysz.semantic.jsession.AnSessionReq.A.synLogin;
import static io.odysz.transact.sql.parts.condition.Funcall.now;

import java.sql.SQLException;
import java.util.ArrayList;

import io.odysz.anson.Anson;
import io.odysz.common.AESHelper2;
import io.odysz.module.rs.AnResultset;
import io.odysz.semantic.DATranscxt;
import io.odysz.semantic.jsession.AnSessionReq;
import io.odysz.semantic.jsession.JUser.JUserMeta;
import io.odysz.semantic.tier.docs.Device;
import io.odysz.semantic.tier.docs.DeviceTableMeta;
import io.odysz.semantic.tier.docs.DocProfile;
import io.odysz.semantics.SemanticObject;
import io.odysz.semantics.IUser;
import io.odysz.semantics.meta.TableMeta;
import io.odysz.semantics.x.SemanticException;
import io.odysz.transact.x.TransException;
import io.oz.jserv.docs.meta.DocOrgMeta;
import io.oz.syn.DBSynTransBuilder;
import io.oz.syn.SyncUser;

/**
 * Doc User, can only be created at server side.
 * 
 * @author odys-z@github.com
 */
public class DocUser extends SyncUser {

	public static JUserMeta userMeta;
	
	static {
		userMeta = new JUserMeta("a_users");
	}

	static final String WebRoot = "web-root";

	long touched;

	String roleName;
	public String orgName;

	public DocUser(String userid, String passwd, String userName) throws SemanticException {
		super(userid, passwd, userName);
	}

	public DocUser(String userid, String passwd) throws SemanticException {
		super(userid, passwd, userid);
	}

	public DocUser(String userid) throws SemanticException {
		super(userid, null, userid);
	}

	public DocUser(SyncUser admin) throws SemanticException {
		this(admin.uid(), admin.pswd(), admin.userName());

		super.roleId(admin.roleId());
		org = admin.orgId();
		orgName = admin.orgName;
	}

	@Override public ArrayList<String> dbLog(ArrayList<String> sqls) { return null; }

	@Override
	public TableMeta meta(String ... connId) throws SQLException, TransException {
		return new JUserMeta("a_users");
	}

	@Override
	public IUser privateKnowledge(String k) {
		knowledge = k;
		return this;
	}

	/** Session Token Knowledge */
	String knowledge;

	@Override
	public String sessionKey() { return knowledge; }

	@Override
	public boolean login(Object reqObj) throws TransException {
		AnSessionReq req = (AnSessionReq)reqObj;
		// 1. encrypt db-uid with (db.pswd, j.iv) => pswd-cipher
		byte[] ssiv = AESHelper2.decode64(req.iv());
		String c = null;
		try { c = AESHelper2.encrypt(userId, pswd, ssiv); }
		catch (Exception e) { throw new TransException (e.getMessage()); }

		// 2. compare pswd-cipher with j.pswd
		if (c.equals(req.token())) {
			touch();
			deviceId = req.deviceId();
			profile = null;

			// since 0.3.7, three kinds of login (see AnSessionReq.A):
			// syn_login     - a peer synode, with req.synodeId: nothing to check. The session keeps
			//                 the synode id in deviceId, where the synchronizing reads the peer synode.
			// regist_login  - a client device: find, restore or register it, and reply a DocProfile
			// login         - a web client (no device), or an old client: verify the device id
			// Checks need the domain, set by the synode application, see syndomx(). Not set,
			// e.g. in docsync tests, keeps the behaviour before 0.3.7.
			if (synLogin.equals(req.a())) {
				deviceId = req.synodeId();
				return true;
			}

			if (devdomx != null)
				try {
					if (registLogin.equals(req.a())) {
						Device dev = registDevice(req.deviceId(), req.devname());
						deviceId = dev.id;

						profile = docProfile(dev);
					}
					else verifyDevice(req.deviceId());
				} catch (SQLException e) {
					throw new TransException(e.getMessage());
				}
			return true;
		}

		return false;
	}

	/**
	 * Replied by AnSession for {@link io.odysz.semantic.jsession.AnSessionReq.A#registLogin}, null otherwise,
	 * so that old clients never receive a type they can't deserialize.
	 * @since 0.3.7
	 */
	DocProfile profile;

	@Override
	public Anson profile() { return profile; }

	/////////////////////////////////////////////////////////////////////////////////////////
	// Device logins, since 0.3.7. See AnSessionReq.A#registLogin for the rules.
	// A device id is prefixed with the synode that issued it, synode0. Only synode0 can tell
	// an id doesn't exist; other synodes can only tell it is not synchronized yet.

	/**
	 * The domain of this synode, whose doc_devices device logins check, see {@link #syndomx(SynDomanager)}.
	 * Not SyncUser.domx, the domain a synode session locks for synchronizing.
	 */
	static SynDomanager devdomx;
	static DBSynTransBuilder devsynt;
	static DeviceTableMeta devm;
	/** For a_orgs (sys-conn) and syn_node (syn-conn), with explicit connections */
	static DATranscxt devst;

	/**
	 * Set the domain for checking / registering devices when users log in.
	 * Called once by the synode application, which serves one domain.
	 * Not called, e.g. in docsync tests, DocUser checks no devices (the behaviour before 0.3.7).
	 *
	 * @param domx null to stop checking devices, e.g. at the end of a test
	 * @throws Exception creating {@link DBSynTransBuilder} failed
	 */
	public static void syndomx(SynDomanager domx) throws Exception {
		if (domx == null) {
			DocUser.devdomx = null;
			DocUser.devsynt = null;
			DocUser.devm = null;
			DocUser.devst = null;
			return;
		}
		DocUser.devsynt = new DBSynTransBuilder(domx);
		DocUser.devm = new DeviceTableMeta(domx.synconn);
		DocUser.devst = new DATranscxt(null);
		DocUser.devdomx = domx;
	}

	/**
	 * The profile replied for regist_login, with what clients used to load with the album's
	 * r/prefs request after login (since 0.3.7 merged into DocProfile):
	 * <ul>
	 * <li>home: the org's home page;</li>
	 * <li>webroot: the album web root, the local one if the org's web node is this synode;</li>
	 * <li>servroot: this synode's jserv.</li>
	 * </ul>
	 * @param dev
	 * @return profile
	 */
	DocProfile docProfile(Device dev) throws TransException, SQLException {
		DocProfile p = new DocProfile();
		p.orgId  = orgId();
		p.domain = devdomx.domain();
		p.synode = devdomx.synode;
		p.device = dev;

		String sysconn = devdomx.syngleton.syncfg.sysconn;
		DocOrgMeta orgm = new DocOrgMeta(sysconn);
		AnResultset rs = ((AnResultset) devst
				.select(orgm.tbl)
				.cols(orgm.homepage, orgm.webNode)
				.whereEq(orgm.pk, orgId())
				.rs(devst.instancontxt(sysconn, this))
				.rs(0))
				.nxt();
		if (rs != null) {
			p.home = rs.getString(orgm.homepage);
			String webnode = rs.getString(orgm.webNode);
			p.webroot = eq(webnode, devdomx.synode)
					? devdomx.syngleton.settings.getLocalWebroot(devdomx.syngleton.syncfg.https)
					: webnode;
		}
		p.servroot = devdomx.findJserv(devst, devdomx.synode, this);
		return p;
	}

	/**
	 * For a = login, the web clients' and old clients' login.
	 *
	 * <ul>
	 * <li>A blank device id: a web client, accepted.</li>
	 * <li>Found in this org's doc_devices: accepted.</li>
	 * <li>Otherwise: rejected. This includes synodes before 1.6.2 (jserv-album 0.8.4), which log in
	 *     to peers with login and their synode id; upgraded synodes use AnSessionReq.A#synLogin.
	 *     Synodes of a domain must therefore be upgraded together.</li>
	 * </ul>
	 *
	 * @param devid
	 * @throws SemanticException the device id is not registered
	 */
	void verifyDevice(String devid) throws TransException, SQLException {
		if (isblank(devid) || findDevice(devid) != null)
			return;

		// Only to word the message: a legacy synode sends its synode id as the device id.
		if (devdomx.nv().containsKey(devid))
			throw new SemanticException(
				"Synode %s logs in with a legacy login. Upgrade all synodes of domain %s together.",
				devid, devdomx.domain());

		throw new SemanticException(
			"Device %s is not registered in domain %s. Please upgrade the client.",
			devid, devdomx.domain());
	}

	/**
	 * For a = regist_login: find, restore or register the device.
	 *
	 * @param devid can be blank
	 * @param devname can be blank, then clients show the device id
	 * @return the device
	 * @throws SemanticException with a json message, reason = device-not-synced | device-unknown | devname-used
	 */
	Device registDevice(String devid, String devname) throws TransException, SQLException {

		if (!isblank(devid)) {
			AnResultset rs = findDevice(devid);
			if (rs != null) {
				String name = rs.getString(devm.devname);
				if (!isblank(devname) && !eq(devname, name)) {
					devsynt.update(devm.tbl, this)
						.nv(devm.devname, devname)
						.whereEq(devm.org, orgId())
						.whereEq(devm.pk, devid)
						.u(devsynt.instancontxt());
					name = devname;
				}
				return new Device(devid, rs.getString(devm.synoder), name);
			}

			String synode0 = issuer(devid);
			if (synode0 == null)
				throw new SemanticException(
					"{\"reason\": \"device-unknown\", \"device\": \"%s\", \"domain\": \"%s\"}",
					devid, devdomx.domain());
			if (!eq(synode0, devdomx.synode))
				throw new SemanticException(
					"{\"reason\": \"device-not-synced\", \"device\": \"%s\", \"synode0\": \"%s\"}",
					devid, synode0);
			// else issued here but the row is gone: register again
		}

		if (!isblank(devname)) {
			AnResultset rs = findDeviceByName(devname);
			if (rs != null) {
				if (eq(rs.getString(devm.owner), uid()))
					// restore, e.g. the client's settings are lost
					return new Device(rs.getString(devm.pk), rs.getString(devm.synoder), devname);
				else throw new SemanticException(
					"{\"reason\": \"devname-used\", \"devname\": \"%s\", \"org\": \"%s\"}",
					devname, orgId());
			}
		}

		SemanticObject res = (SemanticObject) devsynt
			.insert(devm.tbl, this)
			.nv(devm.synoder, devdomx.synode)
			.nv(devm.devname, ifnull(devname, ""))
			.nv(devm.owner, uid())
			.nv(devm.cdate, now())
			.nv(devm.org, orgId())
			.ins(devsynt.instancontxt());

		return new Device(res.resulve(devm.tbl, devm.pk, -1), devdomx.synode, ifnull(devname, ""));
	}

	AnResultset findDevice(String devid) throws TransException, SQLException {
		return ((AnResultset) devsynt
			.select(devm.tbl)
			.cols(devm.pk, devm.devname, devm.synoder, devm.owner)
			.whereEq(devm.org, orgId())
			.whereEq(devm.pk, devid)
			.rs(devsynt.instancontxt())
			.rs(0))
			.nxt();
	}

	AnResultset findDeviceByName(String devname) throws TransException, SQLException {
		return ((AnResultset) devsynt
			.select(devm.tbl)
			.cols(devm.pk, devm.devname, devm.synoder, devm.owner)
			.whereEq(devm.org, orgId())
			.whereEq(devm.devname, devname)
			.rs(devsynt.instancontxt())
			.rs(0))
			.nxt();
	}

	/**
	 * @param devid
	 * @return the longest synode id of the domain prefixing devid, or null
	 */
	static String issuer(String devid) {
		String synode0 = null;
		for (String n : devdomx.nv().keySet())
			if (devid.startsWith(n) && (synode0 == null || n.length() > synode0.length()))
				synode0 = n;
		return synode0;
	}
}
