package io.oz.album.helpers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.DynamicContainer.dynamicContainer;
import static org.junit.jupiter.api.DynamicTest.dynamicTest;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DynamicNode;
import org.junit.jupiter.api.TestFactory;

import io.odysz.common.Utils;
import io.oz.album.peer.PhotoRec;

/**
 * CI test (.github/workflows/exif-parse-test.yml): with the exiftool of -Dexiftool, are the fields a
 * synode stores produced for the test media: file type, mime type, size, geo-location (x, y),
 * width / height, rotation?
 *
 * <ul>
 * <li>required: {@link ExifRequired}, stable output first, then guessing;</li>
 * <li>guess only: the same from the readable output alone (the fallback works on its own);</li>
 * <li>the current parser, {@link Exiftool#parseExif(PhotoRec, String)}: reported, not checked.</li>
 * </ul>
 *
 * Writes report.md and each file's raw outputs into -Dout.
 */
class ExifParseTest {

	/** Expected values; null: not checked. */
	static class Expect {
		final String path, type, mime;
		Integer w, h, rot;
		Double x, y;
		/** false: no geo-location; null: not checked */
		Boolean geo = false;

		Expect(String path, String type, String mime) {
			this.path = path; this.type = type; this.mime = mime;
		}
		Expect wh(int w, int h) { this.w = w; this.h = h; return this; }
		Expect rot(int r) { rot = r; return this; }
		/** x = longitude, y = latitude */
		Expect geo(double x, double y) { this.x = x; this.y = y; geo = true; return this; }
		Expect anyGeo() { geo = null; return this; }
	}

	static final String test = "jserv-album/test/res/";
	static final String vol = "jserv-album/volume-dynamo/";
	static final String anc = "docsync.jserv/src/test/res/anclient.java/";

	static final List<Expect> expects = List.of(
		new Expect(test + "142x80.gif", "GIF", "image/gif").wh(142, 80).rot(0),
		new Expect(test + "182x121.png", "PNG", "image/png").wh(182, 121).rot(0),
		new Expect(test + "300x150.jpg", "JPEG", "image/jpeg").wh(300, 150).rot(0),
		new Expect(test + "ca-us.png", "PNG", "image/png").wh(256, 256).rot(0),
		new Expect(test + "no-exif.jpg", "JPEG", "image/jpeg").wh(1200, 675).rot(0),
		new Expect(test + "my.jpg", "JPEG", "image/jpeg").wh(512, 339).rot(0),     // GPS IFD, version only
		new Expect(test + "512x512.svg", "SVG", "image/svg+xml"),
		new Expect(test + "C0000006 IMG_20230816_111535.jpg", "JPEG", "image/jpeg")
			.wh(4896, 6528).rot(0).geo(103.827362, 30.724161),
		new Expect(test + "C000000D VID_20230831_200144.mp4", "MP4", "video/mp4").wh(1080, 2400).rot(90).anyGeo(),

		new Expect(vol + "becky/2023_12/C000000E 20231211_152050.jpg", "JPEG", "image/jpeg")
			.wh(800, 600).rot(0).anyGeo(),                                          // GPS with zero denominators
		new Expect(vol + "ody/2019_08/00001m my.jpg", "JPEG", "image/jpeg").wh(276, 183).rot(0),
		new Expect(vol + "ody/2019_08/DSC_0005.JPG", "JPEG", "image/jpeg").wh(4928, 3264).rot(0),
		new Expect(vol + "ody/2019_08/DSC_0124.JPG", "JPEG", "image/jpeg").wh(4928, 3264).rot(0),
		new Expect(vol + "ody/2021_08/IMG_20210826.jpg", "JPEG", "image/jpeg")
			.wh(2736, 3648).rot(0).geo(103.767487, 31.092976),                   // EXIF Orientation 0
		new Expect(vol + "ody/2021_10/IMG_20211005.jpg", "JPEG", "image/jpeg")
			.wh(2448, 3264).rot(0).geo(102.100479, 31.917921),
		new Expect(vol + "ody/2021_12/DSC_0753.JPG", "JPEG", "image/jpeg").wh(4928, 3264).rot(0),
		new Expect(vol + "ody/2021_12/DSC_0827.JPG", "JPEG", "image/jpeg").wh(4928, 3264).rot(0),
		new Expect(vol + "ody/2021_12/DSC_0880.JPG", "JPEG", "image/jpeg").wh(4928, 3264).rot(0),
		new Expect(vol + "ody/2022_02/00000P my.jpg", "JPEG", "image/jpeg").wh(1597, 898).rot(0),
		new Expect(vol + "ody/2022_02/00000Q my.jpg", "PNG", "image/png").wh(182, 121).rot(0), // a PNG named .jpg
		new Expect(vol + "ody/2022_02/00000R my.jpg", "JPEG", "image/jpeg").wh(1920, 640).rot(0),
		new Expect(vol + "ody/2022_02/00000S my.jpg", "JPEG", "image/jpeg").wh(690, 387).rot(0),
		new Expect(vol + "ody/2022_02/00000T my.jpg", "JPEG", "image/jpeg").wh(612, 459).rot(0),
		new Expect(vol + "ody/2022_08/00000082 IMG_20220812_105332.jpg", "JPEG", "image/jpeg")
			.wh(3147, 1461).rot(0).geo(100.637711, 30.148472),                   // = jserv-sandbox's h_photos row
		new Expect(vol + "ody/2024_01/C000000D Screenshot_20240107_181852_com.tencent.mm.jpg", "JPEG", "image/jpeg")
			.wh(1080, 2400).rot(0),

		new Expect(anc + "1-pdf.pdf", "PDF", "application/pdf"),
		new Expect(anc + "2-ontario.gif", "GIF", "image/gif").wh(320, 240).rot(0),
		new Expect(anc + "3-birds.wav", "WAV", "audio/x-wav"),
		new Expect(anc + "4-T.png", "PNG", "image/png").wh(32, 48).rot(0),
		new Expect(anc + "5-A.png", "PNG", "image/png").wh(32, 48).rot(0),
		new Expect(anc + "6-N.jpg", "JPEG", "image/jpeg").wh(32, 48).rot(0),
		new Expect(anc + "7-K.jpg", "JPEG", "image/jpeg").wh(32, 48).rot(0),
		new Expect(anc + "Amelia Anisovych.mp4", "MP4", "video/mp4").anyGeo()
	);

	/** In -Dgen, made by the workflow with the exiftool tested: 6-N.jpg with EXIF Orientation = 6 */
	static final Expect orient6 = new Expect("orient6.jpg", "JPEG", "image/jpeg").wh(32, 48).rot(90);

	static List<String> exiftool;
	static String version;
	static Path root, out, gen;
	static final List<String> report = new ArrayList<String>();
	static String note = "";

	@BeforeAll
	static void init() throws Exception {
		exiftool = List.of(System.getProperty("exiftool", "exiftool"));
		root = Paths.get(System.getProperty("root", "../..")).toAbsolutePath().normalize();
		out = Paths.get(System.getProperty("out", "target/exif-parse"));
		String g = System.getProperty("gen", "");
		gen = g.isBlank() ? null : Paths.get(g);
		Files.createDirectories(out.resolve("raw"));

		List<String> cmd = new ArrayList<String>(exiftool);
		cmd.add("-ver");
		version = ExifRequired.run(cmd).trim();
		assertTrue(version.matches("\\d+\\.\\d+.*"), "exiftool -ver: " + version);
		Utils.logi("[ExifParseTest] %s, version %s", exiftool, version);

		Exiftool.cmd = exiftool.get(0);
	}

	@TestFactory
	Stream<DynamicNode> testMedia() {
		List<Expect> all = new ArrayList<Expect>(expects);
		if (gen != null && Files.isRegularFile(gen.resolve(orient6.path)))
			all.add(orient6);
		else note = "> orient6.jpg was not generated (-Dgen): EXIF Orientation 6 not tested\n";

		return all.stream().map(e -> {
			Path f = gen != null && e == orient6 ? gen.resolve(e.path) : root.resolve(e.path);
			return dynamicContainer(e.path, Stream.of(
				dynamicTest("required", () -> check(e, f, false)),
				dynamicTest("guess only", () -> check(e, f, true))));
		});
	}

	static void check(Expect e, Path f, boolean guessOnly) throws Exception {
		assertTrue(Files.isRegularFile(f), "test media: " + f);
		ExifRequired r = ExifRequired.parse(exiftool, f, guessOnly);

		String name = f.getFileName().toString();
		if (!guessOnly) {
			Files.writeString(out.resolve("raw/" + name + ".s-n.txt"), String.valueOf(r.stableOut));
			Files.writeString(out.resolve("raw/" + name + ".txt"), String.valueOf(r.readableOut));
			report.add(String.format("| %s | %s | %s |", name, r.row(), current(f)));
		}
		Utils.logi("[%s%s] %s", name, guessOnly ? " guess only" : "", r);

		String m = name + (guessOnly ? " (guess only): " : ": ");
		assertEquals(e.type, r.fileType, m + "file type");
		assertEquals(e.mime, r.mime, m + "mime type");
		assertEquals(Files.size(f), r.size, m + "size");
		if (r.exifSize != null)
			assertEquals(r.size, r.exifSize.longValue(), m + "exiftool FileSize");

		if (e.w != null) {
			assertNotNull(r.width, m + "width, height");
			assertEquals(e.w + "x" + e.h, r.width + "x" + r.height, m + "width, height");
		}
		if (e.rot != null)
			assertEquals(e.rot, r.rotation, m + "rotation");

		if (Boolean.TRUE.equals(e.geo)) {
			assertNotNull(r.lon, m + "geo x (longitude)");
			assertEquals(e.x, r.lon, 1e-5, m + "geo x (longitude)");
			assertEquals(e.y, r.lat, 1e-5, m + "geo y (latitude)");
		}
		else if (Boolean.FALSE.equals(e.geo)) {
			assertNull(r.lon, m + "no geo x expected");
			assertNull(r.lat, m + "no geo y expected");
		}
	}

	/** The current parser with the same exiftool, for the report. */
	static String current(Path f) {
		try {
			PhotoRec p = new PhotoRec();
			Exiftool.parseExif(p, f.toString());
			return String.format("%s / %s / %s / %s / %s",
				p.geox, p.geoy, Arrays.toString(p.widthHeight), p.rotation, p.mime).replace("|", "\\|");
		} catch (Throwable t) {
			return "error: " + t;
		}
	}

	@AfterAll
	static void report() throws IOException {
		List<String> md = new ArrayList<String>();
		md.add(String.format("### exiftool %s (%s)\n", version, System.getProperty("os.name")));
		if (!note.isEmpty()) md.add(note);
		md.add("| file | type | mime | w x h | rotation | x, y | not stable | current parser: geox / geoy / w-h / rotation / mime |");
		md.add("|---|---|---|---|---|---|---|---|");
		md.addAll(report);
		Files.write(out.resolve("report.md"), md, StandardCharsets.UTF_8);
	}
}
