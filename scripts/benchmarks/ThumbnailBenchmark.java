import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import java.io.File;
import java.util.Arrays;
import java.util.Locale;
import net.pms.PMS;
import net.pms.configuration.UmsConfiguration;
import net.pms.dlna.DLNAThumbnail;
import net.pms.encoders.EngineFactory;
import net.pms.formats.Format;
import net.pms.formats.FormatFactory;
import net.pms.media.MediaInfo;
import net.pms.parsers.Parser;
import net.pms.service.Services;
import net.pms.store.ThumbnailSource;
import org.slf4j.LoggerFactory;
import net.pms.util.InputFile;

/**
 * Run from the checkout with Java 17+ and ffmpeg on PATH:
 * mvn resources:resources compiler:compile dependency:build-classpath -Dmdep.outputFile=target/benchmark-cp
 * java -cp "target/classes:$(cat target/benchmark-cp)" scripts/benchmarks/ThumbnailBenchmark.java file.mp4 4 5
 * Times uncached Parser.getThumbnail calls in one UMS JVM, including DLNA conversion.
 */
class ThumbnailBenchmark {
	private static final int WARMUPS = 3;
	private static final int RUNS = 9;

	public static void main(String[] args) throws Exception {
		if (args.length < 2) {
			throw new IllegalArgumentException("Expected a video file and one or more seek positions in seconds");
		}
		((Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME)).setLevel(Level.WARN);
		UmsConfiguration config = new UmsConfiguration(false);
		config.setExternalNetwork(false);
		PMS.setConfiguration(config);
		PMS.configureJNA();
		Services.create();
		try {
			EngineFactory.initialize();
			File file = new File(args[0]).getAbsoluteFile();
			Format format = FormatFactory.getAssociatedFormat(file.getName());
			InputFile input = new InputFile();
			input.setFile(file);
			MediaInfo media = new MediaInfo();
			Parser.parse(media, input, format, Format.VIDEO);
			for (int i = 1; i < args.length; i++) {
				double seconds = Double.parseDouble(args[i]);
				long[][] times = new long[2][RUNS];
				int fallbacks = 0;
				for (int pair = 0; pair < WARMUPS + RUNS; pair++) {
					for (int pass = 0; pass < 2; pass++) {
						int method = (pair + pass) % 2;
						config.setUseJCodecForVideoThumbs(method == 1);
						ThumbnailSource expected = method == 1 ? ThumbnailSource.JCODEC_SEEK : ThumbnailSource.FFMPEG_SEEK;
						media.setThumbnailSource(ThumbnailSource.UNKNOWN);
						long start = System.nanoTime();
						DLNAThumbnail image = Parser.getThumbnail(media, input, format, Format.VIDEO, seconds);
						long elapsed = System.nanoTime() - start;
						boolean fallback = method == 1 && media.getThumbnailSource() == ThumbnailSource.FFMPEG_SEEK;
						if (image == null || (media.getThumbnailSource() != expected && !fallback)) {
							throw new IllegalStateException("Expected " + expected + ", got " + media.getThumbnailSource() + " at " + seconds);
						}
						if (pair >= WARMUPS) {
							times[method][pair - WARMUPS] = elapsed;
							if (fallback) {
								fallbacks++;
							}
						}
					}
				}
				for (int method = 0; method < 2; method++) {
					Arrays.sort(times[method]);
					System.out.printf(Locale.ROOT, "%s %.1fs %s median %.1f ms (n=%d, fallbacks=%d)%n",
						file.getName(), seconds, method == 1 ? "JCodec" : "FFmpeg", times[method][RUNS / 2] / 1e6, RUNS, method == 1 ? fallbacks : 0);
				}
			}
		} finally {
			Services.destroy();
		}
	}
}
