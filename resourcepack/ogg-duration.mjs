import fs from "node:fs";

const OGG_CAPTURE = Buffer.from("OggS", "ascii");
const VORBIS_IDENT = Buffer.from([0x01, 0x76, 0x6f, 0x72, 0x62, 0x69, 0x73]); // "\x01vorbis"

/**
 * Pure-Node Ogg Vorbis duration reader.
 * Extracts sample rate from the `\x01vorbis` identification header and total
 * PCM sample count (`granule_position`) from the final OggS page header.
 */
export function parseOggDuration(buf, label = "<buffer>") {
  if (!Buffer.isBuffer(buf) || buf.length < 58) {
    throw new Error(`Invalid or truncated Ogg file: ${label}`);
  }
  if (!buf.subarray(0, 4).equals(OGG_CAPTURE)) {
    throw new Error(`Missing leading OggS capture pattern in ${label}`);
  }

  const headerLimit = Math.min(buf.length, 4096);
  const vorbisIdx = buf.subarray(0, headerLimit).indexOf(VORBIS_IDENT);
  if (vorbisIdx === -1 || vorbisIdx + 16 > buf.length) {
    throw new Error(`Missing Vorbis identification header in ${label}`);
  }

  const sampleRate = buf.readUInt32LE(vorbisIdx + 12);
  if (sampleRate <= 0) {
    throw new Error(`Invalid sampleRate=${sampleRate} in ${label}`);
  }

  // Scan backward from EOF for the last structurally valid OggS page header.
  let granulePos = -1;
  for (let i = buf.length - 27; i >= 0; i--) {
    if (
      buf[i] === 0x4f && // 'O'
      buf[i + 1] === 0x67 && // 'g'
      buf[i + 2] === 0x67 && // 'g'
      buf[i + 3] === 0x53 && // 'S'
      buf[i + 4] === 0x00 && // stream_structure_version
      (buf[i + 5] & 0xf8) === 0x00 // only valid header_type bits 0..2
    ) {
      const pageSegments = buf[i + 26];
      const segTableEnd = i + 27 + pageSegments;
      if (segTableEnd > buf.length) continue;
      let bodyLen = 0;
      for (let s = 0; s < pageSegments; s++) {
        bodyLen += buf[i + 27 + s];
      }
      if (segTableEnd + bodyLen > buf.length) continue;
      const gp = Number(buf.readBigInt64LE(i + 6));
      if (gp > 0) {
        granulePos = gp;
        break;
      }
    }
  }

  if (granulePos <= 0) {
    throw new Error(`Invalid granulePos=${granulePos} in ${label}`);
  }

  const durationMs = Math.round((granulePos / sampleRate) * 1000);
  if (durationMs <= 0) {
    throw new Error(`Computed non-positive durationMs=${durationMs} in ${label}`);
  }

  return { durationMs, sampleRate, granulePos };
}

export function getOggDuration(filePath) {
  return parseOggDuration(fs.readFileSync(filePath), filePath);
}
