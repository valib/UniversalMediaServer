/*
 * This file is part of Universal Media Server, based on PS3 Media Server.
 *
 * This program is a free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the Free
 * Software Foundation; version 2 of the License only.
 *
 * This program is distributed in the hope that it will be useful, but WITHOUT
 * ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS
 * FOR A PARTICULAR PURPOSE. See the GNU General Public License for more
 * details.
 *
 * You should have received a copy of the GNU General Public License along with
 * this program; if not, write to the Free Software Foundation, Inc., 51
 * Franklin Street, Fifth Floor, Boston, MA 02110-1301, USA.
 */
package net.pms.parsers;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import net.coobird.thumbnailator.Thumbnails;
import net.pms.configuration.FormatConfiguration;
import net.pms.dlna.DLNAThumbnail;
import net.pms.media.MediaInfo;
import org.bytedeco.ffmpeg.avformat.AVStream;
import org.bytedeco.ffmpeg.global.avutil;
import static org.bytedeco.ffmpeg.global.avutil.AV_NOPTS_VALUE;
import org.bytedeco.javacv.FFmpegFrameGrabber;
import org.bytedeco.javacv.Frame;
import org.bytedeco.javacv.Java2DFrameConverter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

final class JavaCVThumbnailer {
	private static final Logger LOGGER = LoggerFactory.getLogger(JavaCVThumbnailer.class);
	private static final int WIDTH = 320;
	private static final int MAX_HEIGHT = 4096;
	private static final boolean AVAILABLE = loadNativeLibraries();

	// Initialize on the first eligible request. Failed native loading is cached by JavaCV.
	private static boolean loadNativeLibraries() {
		try {
			FFmpegFrameGrabber.tryLoad();
			avutil.av_log_set_level(avutil.AV_LOG_ERROR);
			return true;
		} catch (FFmpegFrameGrabber.Exception | LinkageError e) {
			LOGGER.debug("JavaCV thumbnail libraries are unavailable", e);
			return false;
		}
	}

	private JavaCVThumbnailer() {
	}

	static DLNAThumbnail getThumbnail(File file, MediaInfo media, int seconds) {
		if (seconds < 0 || media.getVideoTrackCount() != 1 || media.getContainer() == null) {
			return null;
		}
		String demuxer = switch (media.getContainer()) {
			case FormatConfiguration.MP4, FormatConfiguration.MOV -> "mov";
			case FormatConfiguration.MKV, FormatConfiguration.WEBM -> "matroska";
			default -> null;
		};
		if (demuxer == null || !AVAILABLE) {
			return null;
		}

		try (FFmpegFrameGrabber grabber = new FFmpegFrameGrabber(file); Java2DFrameConverter converter = new Java2DFrameConverter()) {
			grabber.setFormat(demuxer);
			grabber.setOption("protocol_whitelist", "file");
			// JavaCV otherwise opens an audio decoder even for grabImage(). Select no matching audio stream.
			grabber.setAudioStream(Integer.MAX_VALUE);
			grabber.start();
			if (!grabber.hasVideo() || grabber.getVideoSideData("Display Matrix") != null) {
				return null;
			}
			int width = grabber.getImageWidth();
			int height = grabber.getImageHeight();
			if (width <= 0 || height <= 0) {
				return null;
			}
			long scaledHeight = 2 * Math.round((WIDTH / 2.0) * height / width);
			if (scaledHeight < 2 || scaledHeight > MAX_HEIGHT) {
				return null;
			}
			grabber.setImageWidth(WIDTH);
			grabber.setImageHeight((int) scaledHeight);
			// The CLI seek is relative to the container, JavaCV's seek is relative to the video stream.
			long containerStart = grabber.getFormatContext().start_time();
			if (containerStart == AV_NOPTS_VALUE) {
				containerStart = 0;
			}
			AVStream video = grabber.getFormatContext().streams(grabber.getVideoStream());
			long videoStart = video.start_time() == AV_NOPTS_VALUE ? containerStart :
				avutil.av_rescale_q(video.start_time(), video.time_base(), avutil.av_get_time_base_q());
			long target = Math.addExact(containerStart, seconds * 1_000_000L);
			grabber.setVideoTimestamp(Math.max(0, Math.subtractExact(target, videoStart)));
			Frame frame;
			do {
				frame = grabber.grabImage();
				if (frame == null) {
					return null;
				}
			} while (frame.timestamp < target);

			ByteArrayOutputStream jpeg = new ByteArrayOutputStream();
			Thumbnails.of(converter.convert(frame)).scale(1).outputFormat("jpeg").outputQuality(0.9).toOutputStream(jpeg);
			return DLNAThumbnail.toThumbnail(jpeg.toByteArray());
		} catch (IOException | RuntimeException | LinkageError e) {
			LOGGER.debug("JavaCV could not create a thumbnail for {}", file, e);
			return null;
		}
	}
}
