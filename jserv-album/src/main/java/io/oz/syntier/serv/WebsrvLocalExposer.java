package io.oz.syntier.serv;

import static io.odysz.common.LangExt.eq;
import static io.odysz.common.Utils.logT;
import static io.odysz.common.Utils.warn;

import java.io.File;
import java.io.IOException;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Set;

import io.odysz.anson.Anson;
import io.odysz.anson.JsonOpt;
import io.odysz.common.FilenameUtils;
import io.odysz.transact.x.TransException;
import io.oz.jserv.docs.syn.SynDomanager;
import io.oz.jserv.docs.syn.singleton.AppSettings;
import io.oz.jserv.docs.syn.singleton.ISynodeLocalExposer;

public class WebsrvLocalExposer implements ISynodeLocalExposer {

	/**
	 * The apk this synode shares (the web pages' /share link and QR code), relative to web-dist: a
	 * fixed path, copied there by jserv-album/tasks.py build() (shared_apk), and written into
	 * host.json's resources at every start, so a package needs no host.json.
	 */
	public static final String shared_apk = "res-vol/portfolio.apk";

	@Override
	public AppSettings onExpose(AppSettings settings, SynDomanager domanager) {

		String domain = domanager.domain();
		if (settings.envars == null)
			settings.envars = new HashMap<String, String>(1);

		try {
			// ExternalHosts hosts = Anson.fromPath(FilenameUtils.rel2abs(settings.startHandler[1]));
			String host_json = settings.getLocalHostJson();
			try {
				// FIXME 0.7.9 should accept back-door configuration
				Thread.sleep(3000);
			} catch (InterruptedException e) {
				e.printStackTrace();
			}
			// A package holds no host.json (web-dist/private/ is not packed: no market's or machine's
			// information in a distribution), so the first start of an installation creates it.
			File hostf = new File(FilenameUtils.rel2abs(host_json));
			ExternalHosts hosts;
			if (hostf.exists())
				hosts = Anson.fromPath(hostf.getAbsolutePath());
			else {
				if (hostf.getParentFile() != null)
					hostf.getParentFile().mkdirs();
				hosts = new ExternalHosts();
				logT(new Object(){}, "Creating %s", hostf.getAbsolutePath());
			}

			String host_dom = hosts.syndomx.get("domain");
			if (host_dom == null) {
				warn("%s has no domain yet: %s, the synode's, is used.", host_json, domain);
				host_dom = domain;
			}
			if (!eq(domain, host_dom))
				warn("Exposing target domain %s != %s, the current domain.", domain, host_dom);

			hosts.host = domanager.synode;

			settings.loadDBLaterservs(domanager.syngleton.syncfg, domanager.synm);
			
			Set<String> synodes = settings.jservNodes();
			if (synodes != null && synodes.size() > 0) {
				hosts.syndomx.clear();
				hosts.syndomx.put("domain", host_dom);

				for (String n : synodes) {
					String jserv = settings.jserv(n);

					logT(new Object(){}, "Exposing jservs");
					logT("%s: %s", n, jserv);
					hosts.syndomx.put(n, jserv);
				}
			}
			
			// the apk shared, at its fixed path; other resources untouched
			hosts.resources.put("apk", shared_apk);
			hosts.toFile(hostf.getAbsolutePath(), JsonOpt.beautify());
			
			logT(new Object(){}, "Exposed service to %s", host_json);
			logT(new Object(){}, hosts.toBlock(JsonOpt.beautify()));
		} catch (IOException | SQLException | TransException e) {
			e.printStackTrace();
		} 
		
		return settings;
	}
}
