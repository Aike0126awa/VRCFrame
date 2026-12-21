package com.vrcframe.app.engine.livephoto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LivePhotoXmpCodecTest {

    private val colorOs17SampleXmp = """
        <x:xmpmeta xmlns:x="adobe:ns:meta/" x:xmptk="Adobe XMP Core Test.SNAPSHOT">
          <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
            <rdf:Description rdf:about=""
                xmlns:hdrgm="http://ns.adobe.com/hdr-gain-map/1.0/"
                xmlns:GCamera="http://ns.google.com/photos/1.0/camera/"
                xmlns:OpCamera="http://ns.oplus.com/photos/1.0/camera/"
                xmlns:Container="http://ns.google.com/photos/1.0/container/"
                xmlns:Item="http://ns.google.com/photos/1.0/container/item/"
              hdrgm:Version="1.0"
              GCamera:MotionPhoto="1"
              GCamera:MotionPhotoVersion="1"
              GCamera:MotionPhotoPresentationTimestampUs="812856"
              OpCamera:MotionPhotoPrimaryPresentationTimestampUs="812856"
              OpCamera:MotionPhotoOwner="oplus"
              OpCamera:OLivePhotoVersion="2"
              OpCamera:FutureColorOsAttr="dynamic_value"
              OpCamera:VideoLength="4652997">
              <Container:Directory>
                <rdf:Seq>
                  <rdf:li rdf:parseType="Resource">
                    <Container:Item
                      Item:Mime="image/jpeg"
                      Item:Semantic="Primary"
                      Item:Length="0"
                      Item:Padding="0"/>
                  </rdf:li>
                  <rdf:li rdf:parseType="Resource">
                    <Container:Item
                      Item:Mime="image/jpeg"
                      Item:Semantic="GainMap"
                      Item:Length="477346"
                      Item:Padding="0"/>
                  </rdf:li>
                  <rdf:li rdf:parseType="Resource">
                    <Container:Item
                      Item:Mime="video/mp4"
                      Item:Semantic="MotionPhoto"
                      Item:Length="5507696"/>
                  </rdf:li>
                </rdf:Seq>
              </Container:Directory>
            </rdf:Description>
          </rdf:RDF>
        </x:xmpmeta>
    """.trimIndent()

    @Test
    fun dynamicallyPreservesAllOpCameraAttributesUpdatesLengthsAndStripsHdrGainMap() {
        val parsed = LivePhotoXmpCodec.parseXmp(colorOs17SampleXmp)
        assertTrue(parsed.isLivePhoto)
        assertEquals(812856L, parsed.presentationTimestampUs)
        assertEquals(5507696L, parsed.containerVideoLength)
        assertEquals(4652997L, parsed.opCameraVideoLength)
        assertEquals("dynamic_value", parsed.opCameraAttributes["FutureColorOsAttr"])

        val newMp4Bytes = 2345678L
        val remuxedXml = LivePhotoXmpCodec.buildRemuxedXmp(parsed, newMp4Bytes)

        // Must strip all hdrgm / GainMap nodes
        assertFalse(remuxedXml.contains("hdrgm"))
        assertFalse(remuxedXml.contains("GainMap"))

        // Re-parse remuxed XMP to verify structural validity and exact lengths
        val reparsed = LivePhotoXmpCodec.parseXmp(remuxedXml)
        assertTrue(reparsed.isLivePhoto)
        assertEquals(812856L, reparsed.presentationTimestampUs)
        assertEquals(newMp4Bytes, reparsed.containerVideoLength)
        assertEquals(newMp4Bytes, reparsed.opCameraVideoLength)
        assertEquals("oplus", reparsed.opCameraAttributes["MotionPhotoOwner"])
        assertEquals("2", reparsed.opCameraAttributes["OLivePhotoVersion"])
        assertEquals("812856", reparsed.opCameraAttributes["MotionPhotoPrimaryPresentationTimestampUs"])
        assertEquals("dynamic_value", reparsed.opCameraAttributes["FutureColorOsAttr"])
    }

    @Test
    fun detectsColorOsStage1LivePhotoFingerprintBit23() {
        // Real ColorOS 17 values captured from device & samples/
        assertTrue(LivePhotoXmpCodec.hasOplusStage1LiveFingerprint("Exif\u0000oplus_276824064".toByteArray()))
        assertTrue(LivePhotoXmpCodec.hasOplusStage1LiveFingerprint("Exif\u0000oplus_10485792".toByteArray()))
        assertFalse(LivePhotoXmpCodec.hasOplusStage1LiveFingerprint("Exif\u0000oplus_268435456".toByteArray()))
        assertFalse(LivePhotoXmpCodec.hasOplusStage1LiveFingerprint("Exif\u0000oplus_2097184".toByteArray()))
        assertFalse(LivePhotoXmpCodec.hasOplusStage1LiveFingerprint("no oplus tag".toByteArray()))
    }
}
