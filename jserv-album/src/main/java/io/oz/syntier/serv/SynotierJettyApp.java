package io.oz.syntier.serv;

import static io.odysz.common.LangExt._0;
import static io.odysz.common.LangExt.f;
import static io.odysz.common.LangExt.isblank;
import static io.odysz.common.LangExt.ifnull;
import static io.odysz.common.LangExt.isNull;
import static io.odysz.common.LangExt.len;
import static io.odysz.common.LangExt.mustnonull;
import static io.odysz.common.Utils.logi;
import static io.odysz.common.Utils.warn;
import static io.odysz.common.Utils.warnT;

import java.nio.file.Paths;
import java.util.concurrent.TimeUnit;
import java.io.File;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Date;
import java.util.EnumSet;

import javax.servlet.DispatcherType;
import javax.servlet.annotation.WebServlet;

import org.apache.commons.daemon.Daemon;
import org.apache.commons.daemon.DaemonContext;
import org.apache.commons.daemon.DaemonInitException;
import org.eclipse.jetty.ee8.servlet.FilterHolder;
import org.eclipse.jetty.ee8.servlet.FilterMapping;
import org.eclipse.jetty.ee8.servlet.ServletContextHandler;
import org.eclipse.jetty.ee8.servlet.ServletHolder;
import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.server.ServerConnector;
import com.google.zxing.WriterException;

import io.odysz.common.Configs;
import io.odysz.common.Configs.keys;
import io.odysz.common.DateFormat;
import io.odysz.common.EnvPath;
import io.odysz.common.FilenameUtils;
import io.odysz.common.Utils;
import io.odysz.semantic.DATranscxt;
import io.odysz.semantic.DA.Connects;
import io.odysz.semantic.jprotocol.AnsonBody;
import io.odysz.semantic.jprotocol.JProtocol;
import io.odysz.semantic.jserv.ServPort;
import io.odysz.semantic.jserv.ServPort.PrintstreamProvider;
import io.odysz.semantic.jserv.R.AnQuery;
import io.odysz.semantic.jserv.U.AnUpdate;
import io.odysz.semantic.jsession.AnSession;
import io.odysz.semantic.jsession.HeartLink;
import io.odysz.semantic.DASemantext;
import io.odysz.semantics.x.SemanticException;
import io.odysz.transact.x.TransException;
import io.odysz.semantic.jserv.helper.QrProps;
import io.odysz.semantic.jserv.helper.QrTerminal;
import io.odysz.semantic.meta.DocRef;
import io.oz.album.peer.PhotoMeta;
import io.oz.album.peer.SynDocollPort;
import io.oz.jserv.docs.syn.DocUser;
import io.oz.jserv.docs.syn.ExpDoctier;
import io.oz.jserv.docs.syn.ExpSynodetier;
import io.oz.jserv.docs.syn.SynDomanager;
import io.oz.jserv.docs.syn.singleton.AppSettings;
import io.oz.jserv.docs.syn.singleton.CrossOriginFilter;
import io.oz.jserv.docs.syn.singleton.ISynodeLocalExposer;
import io.oz.jserv.docs.syn.singleton.Syngleton;
import io.oz.sdoc.puck.ResPublisher;
import io.oz.sdoc.rst.HtmlBuilder;
import io.oz.sdoc.tier.DoctreeTier;
import io.oz.sdoc.docx.Rstree;
import io.oz.sdoc.docx.DocxWalker;
import io.oz.sdoc.tier.Doctree206Serv;
import io.oz.syn.DBSynTransBuilder;
import io.oz.syn.SyncUser;
import io.oz.syn.SynodeMode;
import io.oz.syn.registry.SynodeConfig;
import io.oz.syn.registry.Syntities;
import io.oz.syn.registry.SyntityReg;
import io.oz.syn.registry.YellowPages;

/**
 * Start an embedded Jetty server for ee8.
 * See <a href='https://stackoverflow.com/a/66368511'>
 * Joakim Erdfelt, Some quick history</a> for why ee8.
 * 
 * <h6>References:</h6>
 * <ol><li><a href='https://www.javacodegeeks.com/wp-content/uploads/2016/09/Jetty-Server-Cookbook.pdf'>
 * Jetty Server Cookbook</a></li>
 * <li><a href='https://github.com/jetty/jetty-examples/tree/12.0.x/embedded'>
 * Github: jetty/jetty-examples/embedded</a></li>
 * <li><a href='https://jetty.org/docs/jetty/12/programming-guide/index.html'>
 * Jetty 12 Programming Guide</a>, Jetty Documentation</li>
 * </ol>
 * 
 * @author odys-z@github.com
 *
 */
public class SynotierJettyApp implements Daemon {
	static final String servpath = "jserv-album";
	
	/**
	 * Override this in a non-typical environment, e.g.
	 * -DWEB-INF=src/main/webapp/WEB-INF for Eclipse tests.
	 */
	public static final String webinf = "WEB-INF";
	/** the doc-tree db's picking list, in the package's bin/, beside resource.json, see io.oz.syn.dbpicks.DbPicks (doctree.jserv) */
	public static final String doctreepicks = "doctree-picks.json";
	public static final String config_xml = "config.xml";
	public static final String settings_json = "settings.json";


	final Syngleton syngleton;

	Server server;

	ServletContextHandler schandler;
	public Syngleton syngleton() { return syngleton; }	

	public String jserv() throws SQLException, TransException {
		return this.syngleton.myjserv();
	}

	private static Winsrv winsrv;
	public static void jvmStart(String[] _args) {
		SynotierJettyApp app = _main(null);
		winsrv = new Winsrv("ok", app);

		String nid = winsrv.app.syngleton.synode();

		Utils.logi("=== Service jvmStart() finished [%s %s: %s] ===",
			DateFormat.formatime_default(new Date()), nid, winsrv.app.syngleton.settings.jserv(nid));
	}
	
	/**
	 * Response to Windows SCM stop commands.
	 * 
	 * @param args
	 * @throws Exception
	 */
	public static void jvmStop(String[] _args) {
	    if (winsrv != null && winsrv.app != null && winsrv.app.server != null) {
	        try {
	            Utils.logi("Starting service shutdown at " + new Date());
	            Server server = winsrv.app.server;

	            Utils.logi("Active threads before stop: " + Thread.getAllStackTraces().keySet().size());
	            Utils.logi("Stopping Jetty server ...");
	            server.stop();

	            // AnSession's scheduler (pool-1-thread-1, non-daemon) is only stopped by
	            // JSingleton.onDestroyed(), a servlet listener the embedded Jetty app doesn't register.
	            // Left running, it keeps the JVM alive and the service STOP_PENDING.
	            AnSession.stopScheduled(5000);
	            Connects.close();

	            Utils.logi("Active threads after stop: " + Thread.getAllStackTraces().keySet().size());
	            Utils.logi("Joining server ...");
	            server.join();

	            Utils.logi("Active threads after join: " + Thread.getAllStackTraces().keySet().size());

	            // List all lingering threads
	            listAllThreads("After resource cleanup");

	            // Interrupt remaining non-daemon threads
	            Thread.getAllStackTraces().keySet().forEach(thread -> {
	                if (!thread.isDaemon() && thread != Thread.currentThread()
	                		&& !"DestroyJavaVM".equals(thread.getName())) {
	                    Utils.logi("Interrupting thread: " + thread.getName());
	                    thread.interrupt();
	                }
	            });

	            // Wait briefly for threads to terminate
	            Thread.sleep(2000); // 5-second grace period
	            int remainingThreads = Thread.getAllStackTraces().keySet().size();
	            Utils.logi("Final thread count: " + remainingThreads);

	            // List threads again after interruption
	            listAllThreads("After thread interruption");

	            // No System.exit() here: called from Procrun's stop thread (StopMode=jvm), it never returns
	            // and the JVM never ends (the service stays STOP_PENDING). Procrun ends the JVM once
	            // this method returns and no non-daemon thread is left (DestroyJavaVM is Procrun's own).
	            Thread.getAllStackTraces().keySet().forEach(thread -> {
	                if (!thread.isDaemon() && thread != Thread.currentThread()
	                		&& !"DestroyJavaVM".equals(thread.getName()))
	                    Utils.warn("Non-daemon thread still alive, the JVM can't end: %s", thread.getName());
	            });

	            Utils.logi("Service stopped cleanly at " + new Date());
	        } catch (Exception e) {
	            e.printStackTrace();
	            Utils.logi("Failed to stop service: " + e.getMessage());
	            winsrv = new Winsrv(e.getClass().getName(), e.getMessage());
	        }
	    } else {
	        Utils.warn("Can't stop synode app. Not started correctly.");
	    }
	}

	/**
	 * Optionally log the stack trace for more detail
	 * @param phase
	 */
	private static void listAllThreads(String phase) {
	    Utils.logi("Listing all threads at phase: " + phase);
	    Thread.getAllStackTraces().forEach((thread, stack) -> {
	    	Utils.logi("Thread Name: %s, ID: %s\n"
	    			+ "State: %s, Is Daemon: %s, Priority: %s",
	    			thread.getName(), thread.getId(),
	    			thread.getStackTrace(), thread.isDaemon(), thread.getPriority());

	        if (stack.length > 0) {
	            Utils.logi("  Stack Trace:");
	            for (StackTraceElement element : stack) {
	                Utils.logi("    " + element.toString());
	            }
	        }
	    });
	    Utils.logi("Total threads: " + Thread.getAllStackTraces().keySet().size());
	}

	public static void main(String[] args) {
		SynotierJettyApp app = _main(args);
		if (app.server != null)
			try {
				app.server.join();
			} catch (InterruptedException e) {
				e.printStackTrace();
			}
	}

	/**
	 * @param args [0] settings.xml
	 * @throws Exception
	 */
	public static SynotierJettyApp _main(String[] args) {
		try {
			// For Eclipse's running as Java Application
			// E. g. -DWEB-INF=src/main/webapp/WEB-INF
			String srcwebinf = ifnull(System.getProperty("WEB-INF"), webinf);
			JProtocol.setup(servpath, SynDocollPort.docoll);

			// before installing, which may create records with auto keys
			Configs.init(srcwebinf);

			// 0.8.1: Not sure if a radix64 id prefixed file name can by synchronized to a case-insensitive file system (Windows) by synodes. 
			mustRadix32(srcwebinf);

			AppSettings settings = AppSettings.checkInstall(servpath,
					srcwebinf, config_xml, _0(args, settings_json), false);

			SynotierJettyApp app = boot(srcwebinf, config_xml, settings)
					.afterboot()
					.print("\n. . . . . . . . Synodtier Jetty Application is running . . . . . . . ");

			return app;
		} catch (Exception e) {
			e.printStackTrace();
			
			warn("Fatal errors there. The process is stopped.");
			System.exit(-1);
			return null;
		}
	}

	/**
	 * Bring up thread to check network changes and expose jserv locally.
	 * @return this
	 */
	SynotierJettyApp afterboot() {
		AppSettings settings = syngleton.settings;
		try {
			SynDomanager mngr = syngleton.domanager(syngleton.syncfg.domain);
			mngr.ipChangeHandler(len(settings.startHandler) == 0
								? null
								: ((ISynodeLocalExposer)Class
									.forName(settings.startHandler[0])
									.getDeclaredConstructor()
									.newInstance()));
		} catch (Exception e) {
			warnT(new Object(){}, "Exposing local resources failed!");
			e.printStackTrace();
		}
		return this;
	}
	
	/**
	 * 
	 * @param webinf
	 * @param config_xml
	 * @param settings
	 * @param oe
	 * @return synotier app
	 * @throws Exception
	 */

	static SynotierJettyApp boot(String webinf, String config_xml, AppSettings settings,
			PrintstreamProvider ... oe) throws Exception {

		Utils.logi("%s : %s", settings.vol_name, EnvPath.getEnv(settings.vol_name));

		Configs.init(webinf);
		mustRadix32(webinf);
		Connects.init(webinf);
		Syngleton.appName = ifnull(Configs.getCfg("app-name"), "Portfolio 0.7");

		mustnonull(settings.rootkey(), f(
				"Rootkey cannot be null for starting App. settings:\n%s", 
				settings.toBlock()));

		String $vol_home = "$" + settings.vol_name;
		YellowPages.load(FilenameUtils.concat(new File(".").getAbsolutePath(),
				webinf, EnvPath.replaceEnv($vol_home)));
		SynodeConfig cfg = YellowPages.synconfig();
		if (cfg.mode == null)
			cfg.mode = SynodeMode.peer;
	
		Syngleton.defltScxt = new DATranscxt(cfg.sysconn);
		AppSettings.rebootdb(cfg, webinf, $vol_home, config_xml, settings.rootkey());

		// updating configuration that's allowed to be re-configured at each time of booting
		AppSettings.updateOrgConfig(cfg, settings);
		
		return createSyndoctierApp(cfg, settings,
					((ArrayList<SyncUser>) YellowPages.robots()).get(0), // or get 'admin'?
					webinf, config_xml, f("%s/%s", $vol_home, "syntity.json"))

				.start(isNull(oe) ? () -> System.out : oe[0],
					  !isNull(oe) && oe.length > 1 ? oe[1] : () -> System.err)
				;
	}

	/**
	 * @param cfg
	 * @param admin 
	 * @throws Exception
	 */
	public SynotierJettyApp(SynodeConfig cfg, SyncUser admin, AppSettings settings) throws Exception {
		syngleton = new Syngleton(cfg, admin, settings);
	}

	/**
	 * Synodes generate auto keys in Radix32 only, on every OS: auto keys prefix file names
	 * in volumes, and are synchronized to synodes on case-insensitive file systems (Windows).
	 * 
	 * @param webinf
	 * @throws SemanticException config.xml/k=file-sys is not a radix 32 keyword,
	 * see {@link DASemantext#isRadix32(String)}
	 */
	static void mustRadix32(String webinf) throws SemanticException {
		String fs = Configs.getCfg(keys.fileSys);
		if (isblank(fs))
			fs = "radix32";
		if (!DASemantext.isRadix32(fs))
			throw new SemanticException(
				"Synodes must generate auto keys in radix 32. Configure %s/config.xml, file-sys = windows (or radix32). Current value: '%s'.",
				webinf, fs);
		DASemantext.file_sys = 0; // read it again, if any key was generated before
	}

	/**
	 * Create an application instance working as a synode tier,
	 * by loading configurations, registering ServPorts.
	 * @param urlpath e. g. jserv-album
	 * @param syntity_json e. g. $VOLUME_HOME/syntity.json
	 * @param admin 
	 * @throws Exception
	 */
	public static SynotierJettyApp createSyndoctierApp(SynodeConfig cfg, AppSettings settings,
			SyncUser admin, String webinf, String config_xml, String syntity_json) throws Exception {

		String synid  = cfg.synode();

		SynotierJettyApp synapp = SynotierJettyApp
						.instanserver(webinf, cfg, admin, settings, config_xml)
						.loadomains(cfg, new DocUser(admin));

		// since 0.8.4, user logins check / register devices in the domain's doc_devices,
		// see AnSessionReq.A#registLogin, DocUser#login()
		DocUser.syndomx(synapp.syngleton.domanager(cfg.domain));

		Utils.logi("------------ Starting %s ... --------------", synid);
	
		Syntities regists = Syntities.load(webinf, syntity_json, 
				(synreg) -> {
					throw new SemanticException("TODO %s (configure an entity table with meta type)", synreg.table);
				});	

		DBSynTransBuilder.synSemantics(new DATranscxt(cfg.synconn), cfg.synconn, synid, regists);

		// semantic-doc's doc-tree tier, and its resources (pictures) for the editor, reading its working copy
		DoctreeTier doctree = new DoctreeTier(SynDocollPort.doctree)
				// an earlier version's doctree.db is upgraded with the package's picking list, <install>/bin/doctree-picks.json
				.conn(Rstree.connect(webinf, settings.volume, synid,
						Paths.get(webinf).toAbsolutePath().normalize().getParent().resolve("bin").resolve(doctreepicks).toString(),
						// the volume's variable, of the db's uris: packages before 0.8.5 (htmlUri), converted when upgraded
						"$" + settings.vol_name),
					synid)
				// the album, h_photos: the docx files to import, and the stories' media, by their records
				.importer(new DocRef().docm(new PhotoMeta(cfg.synconn)), DocxWalker::blocks)
				// the html packages and the stories' pages are recorded in the album as the users' docs, synchronized
				.domx(synapp.syngleton.domanager(cfg.domain))
				// docs are published at the html-service of this machine (loopback: its port is localhost only)
				.publisher(new ResPublisher(f("http://127.0.0.1:%s", settings.webport), SynDocollPort.respaths));

		// a committed doc's html is built here, with the template and the Sphinx of settings.json (ISSUE sdoc-sphinx-venv)
		String sdocTemplate = settings.sdocTemplateSource();
		String sphinx = sphinxVersion(settings.sdocSphinx);
		if (sdocTemplate == null)
			warn("No doc template in %s: committed docs are not built to html, nor published.", settings.sdocTemplateRoot);
		else if (sphinx == null)
			warn("%s is not usable: committed docs are not built to html, nor published. Install Sphinx in synode.py's venv, "
				+ "<venv>/bin/pip install sphinx sphinx_rtd_theme docutils, and set settings.json/sdocSphinx.", settings.sdocSphinx);
		else {
			logi("[Sphinx] %s: %s", settings.sdocSphinx, sphinx);
			doctree.builder(new HtmlBuilder(sdocTemplate, settings.sdocSphinx));
		}

		return registerPorts(synapp, cfg.synconn,
				AnSession.init(cfg.sysconn), new AnQuery(), new AnUpdate(),
				new AlbumEcho(settings, cfg), new HeartLink(),
				new SynDocollects(cfg.sysconn, synapp.syngleton.domanager(cfg.domain), cfg, settings))
			.addDocServPort(cfg, regists.syntities)
			.addSynodetier(synapp, cfg)
			.addServPort(doctree)
			.addServPort(new Doctree206Serv(SynDocollPort.doctree206, doctree))
			.allowCors(synapp.schandler)
			;
	}

	private SynotierJettyApp addSynodetier(SynotierJettyApp synapp, SynodeConfig cfg)
			throws Exception {
		SynDomanager domanger = synapp.syngleton.domanager(cfg.domain);
		ExpSynodetier syncer = new ExpSynodetier(domanger)
								.syncIn(cfg.syncIns,
									(c, r, args) -> Utils.warn("[Syn-worker ERROR] code: %s, msg: %s", c, r));
		addServPort(syncer);
		return this;
	}

	/**
	 * @param sphinx e.g. settings.json/sdocSphinx
	 * @return what "sphinx --version" prints; null if it can't be run
	 */
	static String sphinxVersion(String sphinx) {
		try {
			Process p = new ProcessBuilder(sphinx, "--version").redirectErrorStream(true).start();
			if (!p.waitFor(30, TimeUnit.SECONDS)) {
				p.destroyForcibly();
				return null;
			}
			String v = new String(p.getInputStream().readAllBytes()).trim();
			return p.exitValue() == 0 ? v : null;
		} catch (Exception e) {
			return null;
		}
	}

	SynotierJettyApp loadomains(SynodeConfig cfg, DocUser admin) throws Exception {
		syngleton.loadomains(cfg, admin);
		return this;
	}

	public SynotierJettyApp addDocServPort(SynodeConfig cfg, ArrayList<SyntityReg> syntities) throws Exception {
		SynDomanager domanger = syngleton.domanager(cfg.domain);

		addServPort(new ExpDoctier(domanger, new DocreateHandler())
				.registSynEvent(cfg, syntities));
		return this;
	}

	public SynotierJettyApp start(PrintstreamProvider out, PrintstreamProvider err) throws Exception {
		printout = out;
		printerr = err;

		ServPort.outstream(printout);
		ServPort.errstream(printout);

		server.start();
		
		return this;
	}

	/**
	 * Start jserv with Jetty, register jserv-ports to Jetty.
	 * 
	 * @param <T> subclass of {@link ServPort}
	 * @param synapp
	 * @param sysconn
	 * @param servports
	 * @return Jetty server, the {@link SynotierJettyApp}
	 * @throws Exception
	 */
	@SafeVarargs
	static public <T extends ServPort<? extends AnsonBody>> SynotierJettyApp registerPorts(
			SynotierJettyApp synapp, String sysconn, T ... servports) throws Exception {

        synapp.schandler = new ServletContextHandler(synapp.server, "/" + servpath);
        for (T t : servports) {
        	synapp.registerServlets(synapp.schandler, t.trb(new DATranscxt(sysconn)));
        }

        return synapp;
	}

    PrintstreamProvider printout;
	PrintstreamProvider printerr;

	<T extends ServPort<? extends AnsonBody>> SynotierJettyApp registerServlets(
    		ServletContextHandler context, T t) {
		WebServlet info = t.getClass().getAnnotation(WebServlet.class);
		mustnonull(info, f("ServPort %s must define @WebServlet", t.getClass().getName()));
		for (String pattern : info.urlPatterns()) {
			context.addServlet(new ServletHolder(t), pattern);
		}
		
		return this;
	}

	public SynotierJettyApp addServPort(ServPort<?> p) {
       	registerServlets(schandler, p);
       	return this;
	}
	
	/**
	 * A stub for implementing SCM stop command. This won't work currently as the method
	 * is called in a different process.
	 * 
	 * @throws Exception
	 */
	public void stop() throws Exception {
		if (server != null)
			server.stop();
	}
	
	static SynotierJettyApp instanserver(String configPath, SynodeConfig cfg, SyncUser admin,
			AppSettings settings, String config_xml) throws Exception {
	
	    SynotierJettyApp synapp = new SynotierJettyApp(cfg, admin, settings);
		Syngleton.defltScxt = new DATranscxt(cfg.sysconn);
    	synapp.server = new Server();

    	ServerConnector jconn = new ServerConnector(synapp.server);
    	jconn.setHost("0.0.0.0");
    	jconn.setPort(settings.port);
    	jconn.setIdleTimeout((long) (settings.connIdleSnds == 0.0 ? 30000 : settings.connIdleSnds * 1000));
    	synapp.server.addConnector(jconn);

	    return synapp;
	}

	private SynotierJettyApp allowCors(ServletContextHandler context) {
		CrossOriginFilter.synode(Syngleton.appName, syngleton().synode());

		FilterHolder holder = new FilterHolder(CrossOriginFilter.class);
		holder.setInitParameter(CrossOriginFilter.ALLOWED_ORIGINS_PARAM, "*");
		holder.setInitParameter(CrossOriginFilter.ACCESS_CONTROL_ALLOW_ORIGIN_HEADER, "*");
		holder.setInitParameter(CrossOriginFilter.ALLOWED_METHODS_PARAM, "GET,POST,HEAD");
		holder.setInitParameter(CrossOriginFilter.ALLOWED_HEADERS_PARAM, "X-Requested-With,Content-Type,Accept,Origin");
		holder.setName("cross-origin");
		FilterMapping fm = new FilterMapping();
		fm.setFilterName("cross-origin");
		fm.setPathSpec("*");
		
		context.addFilter(holder, "/*", EnumSet.of(DispatcherType.REQUEST));
		
		return this;
	}

	public SynotierJettyApp print(String... msg) {
		try {
			String qr = f("%s\n%s", syngleton.synode(), syngleton.settings.jserv(syngleton.synode()));
			Utils.logi("%s\nSynode %s", _0(msg, ""), qr);
			QrTerminal.print(qr, new QrProps(true));
		} catch (WriterException e) {
			e.printStackTrace();
		}
		return this;
	}

	@Override
	public void init(DaemonContext context) throws DaemonInitException, Exception {
	}

	@Override
	public void start() throws Exception {
		jvmStart(null);
	}

	@Override
	public void destroy() {
		jvmStop(null);
	}
}
