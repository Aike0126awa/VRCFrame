package com.vrcframe.app.engine.livephoto

import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Parses and generates Motion Photo v2 + ColorOS Oplus Live Photo XMP metadata.
 *
 * Key design principles (verified against real ColorOS 17 samples):
 * - Dynamically collects and preserves ALL `OpCamera:*` attributes without hardcoding version values.
 * - Preserves cover frame timestamps (`GCamera:MotionPhotoPresentationTimestampUs`,
 *   `OpCamera:MotionPhotoPrimaryPresentationTimestampUs`, etc.).
 * - Updates both `Container:Item[MotionPhoto]/Item:Length` and `OpCamera:VideoLength` to the exact
 *   remuxed MP4 byte length.
 * - Only declares a gain map when the framed auxiliary JPEG is available.
 */
object LivePhotoXmpCodec {

    private const val NS_GCAMERA = "http://ns.google.com/photos/1.0/camera/"
    private const val NS_VIVO = "http://ns.vivo.com/photos/1.0/camera/"
    private const val NS_MI = "http://ns.xiaomi.com/photos/1.0/camera/"
    private const val NS_OPCAMERA = "http://ns.oplus.com/photos/1.0/camera/"
    private const val NS_CONTAINER = "http://ns.google.com/photos/1.0/container/"
    private const val NS_ITEM = "http://ns.google.com/photos/1.0/container/item/"

    private const val OPLUS_LIVE_PHOTO_FLAG_BIT = 0x00800000L // Bit 23 in EXIF `oplus_<tagflags>`
    private val OPLUS_TAGFLAGS_REGEX = Regex("oplus_(\\d+)")

    /**
     * Detects ColorOS 17's Stage-1 Live Photo fingerprint from EXIF header bytes (first ~64 KB)
     * before Stage-2 MP4 is appended: `oplus_<tagflags>` has bit 23 (0x00800000) set.
     */
    fun hasOplusStage1LiveFingerprint(headerBytes: ByteArray): Boolean {
        val len = headerBytes.size.coerceAtMost(65536)
        val ascii = String(headerBytes, 0, len, Charsets.ISO_8859_1)
        val match = OPLUS_TAGFLAGS_REGEX.find(ascii) ?: return false
        val flags = match.groupValues[1].toLongOrNull() ?: return false
        return (flags and OPLUS_LIVE_PHOTO_FLAG_BIT) != 0L
    }

    data class LivePhotoXmpInfo(
        val isLivePhoto: Boolean,
        val presentationTimestampUs: Long? = null,
        val containerVideoLength: Long? = null,
        val opCameraVideoLength: Long? = null,
        val microVideoOffset: Long? = null,
        val hasMicroVideoV1: Boolean = false,
        /** Ordered map of localName -> value for all `OpCamera:*` attributes found in source XMP. */
        val opCameraAttributes: Map<String, String> = emptyMap(),
        val vivoAttributes: Map<String, String> = emptyMap(),
        val miDescriptor: String? = null,
    )

    fun parseXmp(xmpXml: String?): LivePhotoXmpInfo {
        if (xmpXml.isNullOrBlank()) {
            return LivePhotoXmpInfo(isLivePhoto = false)
        }

        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
        }
        val doc = runCatching {
            factory.newDocumentBuilder().parse(InputSource(StringReader(xmpXml.trim())))
        }.getOrNull() ?: return LivePhotoXmpInfo(isLivePhoto = false)

        var motionPhotoFlag = false
        var microVideoFlag = false
        var presentationTs: Long? = null
        var microVideoOffset: Long? = null
        var containerVideoLength: Long? = null
        val vivo = linkedMapOf<String, String>()
        var miDescriptor: String? = null
        val opCameraAttrs = LinkedHashMap<String, String>()

        val allElements = doc.getElementsByTagName("*")
        for (i in 0 until allElements.length) {
            val el = allElements.item(i) as? Element ?: continue
            val attrs = el.attributes

            // Inspect attributes on rdf:Description and Container:Item
            var itemSemantic: String? = null
            var itemMime: String? = null
            var itemLength: Long? = null

            for (j in 0 until attrs.length) {
                val attr = attrs.item(j)
                val ns = attr.namespaceURI
                val local = attr.localName ?: attr.nodeName.substringAfter(':')
                val rawName = attr.nodeName
                val value = attr.nodeValue?.trim().orEmpty()

                if (rawName.startsWith("xmlns")) continue

                when {
                    ns == NS_VIVO -> vivo[local] = value
                    ns == NS_MI && local == "XMPMeta" && "<video_madrid_image " in value &&
                        "offset=\"0\"" in value && "length=\"0\"" in value -> miDescriptor = value
                    ns == NS_OPCAMERA || rawName.startsWith("OpCamera:") -> {
                        opCameraAttrs[local] = value
                    }
                    ns == NS_GCAMERA || rawName.startsWith("GCamera:") -> {
                        when (local) {
                            "MotionPhoto" -> if (value == "1") motionPhotoFlag = true
                            "MicroVideo" -> if (value == "1") microVideoFlag = true
                            "MotionPhotoPresentationTimestampUs",
                            "MicroVideoPresentationTimestampUs" -> {
                                value.toLongOrNull()?.let { presentationTs = it }
                            }
                            "MicroVideoOffset" -> {
                                value.toLongOrNull()?.let { microVideoOffset = it }
                            }
                        }
                    }
                    ns == NS_ITEM || rawName.startsWith("Item:") -> {
                        when (local) {
                            "Semantic" -> itemSemantic = value
                            "Mime" -> itemMime = value
                            "Length" -> itemLength = value.toLongOrNull()
                        }
                    }
                }
            }

            val isVideoContainerItem =
                itemSemantic.equals("MotionPhoto", ignoreCase = true) ||
                    itemMime.equals("video/mp4", ignoreCase = true)
            if (isVideoContainerItem && itemLength != null && itemLength > 0L) {
                containerVideoLength = itemLength
                motionPhotoFlag = true
            }
        }

        val opVideoLen = opCameraAttrs["VideoLength"]?.toLongOrNull()
        val isLive = motionPhotoFlag ||
            microVideoFlag ||
            containerVideoLength != null ||
            (opVideoLen != null && opVideoLen > 0L) ||
            opCameraAttrs.containsKey("OLivePhotoVersion")

        return LivePhotoXmpInfo(
            isLivePhoto = isLive,
            presentationTimestampUs = presentationTs,
            containerVideoLength = containerVideoLength,
            opCameraVideoLength = opVideoLen,
            microVideoOffset = microVideoOffset,
            hasMicroVideoV1 = microVideoFlag || microVideoOffset != null,
            vivoAttributes = vivo,
            miDescriptor = miDescriptor,
            opCameraAttributes = opCameraAttrs,
        )
    }

    /**
     * Generates a clean Motion Photo v2 XMP packet with dynamic ColorOS `OpCamera:*` passthrough,
     * optional MicroVideo v1 dual-compatibility attributes (for HyperOS 3 / ZTE MyOS), exact
     * [newMp4LengthBytes] (and optional trailing bytes for Huawei/Honor `LIVE_` footer), and an optional newly framed gain map.
     */
    fun buildRemuxedXmp(
        original: LivePhotoXmpInfo,
        newMp4LengthBytes: Long,
        trailingBytesAfterMp4: Long = 0L,
        primaryPadding: Int = 0,
        gainMapLength: Int = 0,
    ): String {
        require(newMp4LengthBytes > 0L) { "MP4 length must be positive" }
        val totalContainerVideoLength = newMp4LengthBytes + trailingBytesAfterMp4.coerceAtLeast(0L)

        val hasOpCamera = original.opCameraAttributes.isNotEmpty()
        val mergedOpAttrs = LinkedHashMap<String, String>()
        if (hasOpCamera) {
            for ((k, v) in original.opCameraAttributes) {
                mergedOpAttrs[k] = v
            }
            // Always update OpCamera:VideoLength to the exact new MP4 byte length
            mergedOpAttrs["VideoLength"] = newMp4LengthBytes.toString()
        }

        val sb = StringBuilder(1024)
        sb.append("<x:xmpmeta xmlns:x=\"adobe:ns:meta/\" x:xmptk=\"VRCFrame\">\n")
        sb.append("  <rdf:RDF xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\">\n")
        sb.append("    <rdf:Description rdf:about=\"\"\n")
        sb.append("        xmlns:GCamera=\"$NS_GCAMERA\"\n")
        if (hasOpCamera) {
            sb.append("        xmlns:OpCamera=\"$NS_OPCAMERA\"\n")
        }
        sb.append("        xmlns:Container=\"$NS_CONTAINER\"\n")
        sb.append("        xmlns:Item=\"$NS_ITEM\"\n")
        if (gainMapLength > 0) sb.append(HDR_ATTRIBUTES)
        sb.append("      GCamera:MotionPhoto=\"1\"\n")
        sb.append("      GCamera:MotionPhotoVersion=\"1\"")

        val ts = original.presentationTimestampUs
        if (ts != null) {
            sb.append("\n      GCamera:MotionPhotoPresentationTimestampUs=\"$ts\"")
        }

        if (original.hasMicroVideoV1 && !hasOpCamera) {
            sb.append("\n      GCamera:MicroVideo=\"1\"")
            sb.append("\n      GCamera:MicroVideoVersion=\"1\"")
            sb.append("\n      GCamera:MicroVideoOffset=\"$totalContainerVideoLength\"")
            if (ts != null) {
                sb.append("\n      GCamera:MicroVideoPresentationTimestampUs=\"$ts\"")
            }
        }

        if (original.vivoAttributes.isNotEmpty()) {
            sb.append("\n      xmlns:VCamera=\"$NS_VIVO\"")
            for ((key, value) in original.vivoAttributes) {
                sb.append("\n      VCamera:$key=\"").append(escapeXmlAttr(value)).append("\"")
            }
        }
        original.miDescriptor?.let {
            sb.append("\n      xmlns:MiCamera=\"$NS_MI\" MiCamera:XMPMeta=\"").append(escapeXmlAttr(it)).append("\"")
        }
        for ((key, value) in mergedOpAttrs) {
            sb.append("\n      OpCamera:").append(key).append("=\"").append(escapeXmlAttr(value)).append("\"")
        }

        sb.append(">\n")
        sb.append("      <Container:Directory>\n")
        sb.append("        <rdf:Seq>\n")
        sb.append("          <rdf:li rdf:parseType=\"Resource\">\n")
        sb.append("            <Container:Item\n")
        sb.append("              Item:Mime=\"image/jpeg\"\n")
        sb.append("              Item:Semantic=\"Primary\"\n")
        sb.append("              Item:Length=\"0\"\n")
        sb.append("              Item:Padding=\"$primaryPadding\"/>\n")
        sb.append("          </rdf:li>\n")
        if (gainMapLength > 0) sb.append(gainMapItem(gainMapLength))
        sb.append("          <rdf:li rdf:parseType=\"Resource\">\n")
        sb.append("            <Container:Item\n")
        sb.append("              Item:Mime=\"video/mp4\"\n")
        sb.append("              Item:Semantic=\"MotionPhoto\"\n")
        sb.append("              Item:Length=\"").append(totalContainerVideoLength).append("\"/>\n")
        sb.append("          </rdf:li>\n")
        sb.append("        </rdf:Seq>\n")
        sb.append("      </Container:Directory>\n")
        sb.append("    </rdf:Description>\n")
        sb.append("  </rdf:RDF>\n")
        sb.append("</x:xmpmeta>")
        return sb.toString()
    }

    private const val HDR_ATTRIBUTES =
        " xmlns:hdrgm=\"http://ns.adobe.com/hdr-gain-map/1.0/\" hdrgm:Version=\"1.0\" "

    private fun gainMapItem(length: Int) =
        """<rdf:li rdf:parseType="Resource"><Container:Item Item:Mime="image/jpeg" Item:Semantic="GainMap" Item:Length="$length"/></rdf:li>"""

    internal fun staticHdrXmp(length: Int): String = """
        <x:xmpmeta xmlns:x="adobe:ns:meta/">
          <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
            <rdf:Description rdf:about="" xmlns:Container="$NS_CONTAINER" xmlns:Item="$NS_ITEM" $HDR_ATTRIBUTES>
              <Container:Directory><rdf:Seq>
                <rdf:li rdf:parseType="Resource"><Container:Item Item:Mime="image/jpeg" Item:Semantic="Primary"/></rdf:li>
                ${gainMapItem(length)}
              </rdf:Seq></Container:Directory>
            </rdf:Description>
          </rdf:RDF>
        </x:xmpmeta>
    """.trimIndent()

    private fun escapeXmlAttr(value: String): String {
        return value
            .replace("&", "&amp;")
            .replace("\"", "&quot;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
    }
}
