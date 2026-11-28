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

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import org.jcodec.api.specific.AVCMP4Adaptor;
import org.jcodec.codecs.h264.H264Utils;
import org.jcodec.common.Codec;
import org.jcodec.common.DemuxerTrackMeta;
import org.jcodec.common.io.NIOUtils;
import org.jcodec.common.io.SeekableByteChannel;
import org.jcodec.common.logging.LogLevel;
import org.jcodec.common.model.Packet;
import org.jcodec.common.model.Picture;
import org.jcodec.common.model.Size;
import org.jcodec.containers.mp4.demuxer.AbstractMP4DemuxerTrack;
import org.jcodec.containers.mp4.demuxer.MP4Demuxer;
import org.jcodec.scale.AWTUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

final class JCodecThumbnailer {
	private static final Logger LOGGER = LoggerFactory.getLogger(JCodecThumbnailer.class);
	private static final int WIDTH = 320;
	private static final long DECODE_TIMEOUT = TimeUnit.SECONDS.toNanos(3);

	// JCodec otherwise writes errors to stdout and keeps decoding with substitute pixels.
	private static final boolean CAN_REPORT_ERRORS = installLogSink();

	private static boolean installLogSink() {
		try {
			org.jcodec.common.logging.Logger.addSink(message -> {
				if (message.getLevel() == LogLevel.ERROR) {
					throw new IllegalStateException(message.getMessage());
				}
				LOGGER.debug("JCodec: {}", message.getMessage());
			});
			return true;
		} catch (IllegalStateException e) {
			LOGGER.debug("JCodec logging was already initialized", e);
			return false;
		}
	}

	private JCodecThumbnailer() {
	}

	/** Returns one JPEG, or null to let FFmpeg handle this input. */
	static byte[] getThumbnail(File file, int seconds) throws IOException {
		if (!CAN_REPORT_ERRORS) {
			return null;
		}
		try (SeekableByteChannel channel = NIOUtils.readableChannel(file)) {
			MP4Demuxer demuxer = MP4Demuxer.createMP4Demuxer(channel);
			if (demuxer.getVideoTracks().size() != 1 || !(demuxer.getVideoTrack() instanceof AbstractMP4DemuxerTrack track)) {
				return null;
			}
			DemuxerTrackMeta meta = track.getMeta();
			if (meta.getCodec() != Codec.H264 || seconds < 0 || seconds >= meta.getTotalDuration()) {
				return null;
			}
			var aspect = meta.getVideoCodecMeta().getPixelAspectRatio();
			if (aspect != null && aspect.getNum() != aspect.getDen()) {
				return null;
			}

			long target = seconds * track.getTimescale();
			if (!track.seekPts(target)) {
				return null;
			}
			int[] keys = meta.getSeekFrames();
			int index = Arrays.binarySearch(keys, (int) track.getCurFrame());
			int previous = index >= 0 ? index : -index - 2;
			if (previous < 0 || !track.gotoFrame(keys[previous])) {
				return null;
			}

			AVCMP4Adaptor decoder = new AVCMP4Adaptor(meta);
			Size size = decoder.getMediaInfo().getDim();
			if (size.getWidth() <= 0 || size.getHeight() <= 0 || size.getWidth() > 2048 || size.getHeight() > 2048 ||
				(long) size.getWidth() * size.getHeight() > 1920L * 1088) {
				return null;
			}
			byte[][] planes = decoder.allocatePicture();
			boolean constantRate = track.getBox().getStts().getEntries().length == 1;
			long start = System.nanoTime();
			Packet packet;
			while (System.nanoTime() - start < DECODE_TIMEOUT && (packet = track.nextFrame()) != null) {
				if (!isDecodableSample(packet.getData(), packet.getFrameNo() == keys[previous])) {
					return null;
				}
				Picture picture = decoder.decodeFrame(packet, planes);
				// B-frames arrive in decode order. Select by presentation timestamp.
				long afterTarget = packet.getPts() - target;
				if (afterTarget == 0 || (constantRate && afterTarget > 0 && afterTarget < packet.getDuration())) {
					return picture == null ? null : toJpeg(AWTUtil.toBufferedImage(picture, meta.getOrientation()));
				}
				if (!constantRate && afterTarget > 0) {
					return null;
				}
			}
			return null;
		} catch (RuntimeException e) {
			LOGGER.debug("JCodec could not decode {}", file, e);
			return null;
		}
	}

	private static boolean isDecodableSample(ByteBuffer packet, boolean firstSample) {
		// JCodec 0.2.5 starts a non-closeable thread pool for multi-slice pictures.
		int slices = 0;
		ByteBuffer nal;
		while ((nal = H264Utils.nextNALUnit(packet)) != null) {
			int type = nal.get(nal.position()) & 31;
			if (type == 1 || type == 5) {
				// An open GOP can start with a non-IDR picture requiring earlier references.
				if (firstSample && type != 5) {
					return false;
				}
				slices++;
			}
		}
		return slices == 1;
	}

	private static byte[] toJpeg(BufferedImage image) throws IOException {
		int height = Math.max(2, 2 * Math.round((WIDTH / 2f) * image.getHeight() / image.getWidth()));
		BufferedImage thumbnail = new BufferedImage(WIDTH, height, BufferedImage.TYPE_3BYTE_BGR);
		Graphics2D graphics = thumbnail.createGraphics();
		try {
			graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
			graphics.drawImage(image, 0, 0, WIDTH, height, null);
		} finally {
			graphics.dispose();
		}
		ByteArrayOutputStream output = new ByteArrayOutputStream();
		try (var stream = new MemoryCacheImageOutputStream(output)) {
			if (!ImageIO.write(thumbnail, "jpeg", stream)) {
				return null;
			}
		}
		return output.toByteArray();
	}
}
