package com.w3wide.resolver.metadata

import org.xml.sax.Attributes
import org.xml.sax.EntityResolver
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler
import java.io.StringReader
import javax.xml.parsers.SAXParserFactory

data class MavenMetadata(
    val release: String? = null,
    val latest: String? = null,
    val versions: List<String> = emptyList(),
    val snapshotTimestamp: String? = null,
    val snapshotBuildNumber: String? = null
) {
    fun resolveSnapshotVersion(baseSnapshotVersion: String): String? {
        val ts = snapshotTimestamp ?: return null
        val build = snapshotBuildNumber ?: return null
        if (!isSafeToken(ts) || !isSafeToken(build)) return null
        val base = if (baseSnapshotVersion.endsWith("-SNAPSHOT", ignoreCase = true)) {
            baseSnapshotVersion.dropLast(9)
        } else {
            baseSnapshotVersion
        }
        return "$base-$ts-$build"
    }

    private fun isSafeToken(value: String): Boolean =
        value.isNotBlank() && value != "." && value != ".." &&
            !value.contains('/') && !value.contains('\\') && !value.contains('\u0000')
}

object MavenMetadataParser {
    fun parse(rawXml: String): MavenMetadata {
        val xml = if (rawXml.isNotEmpty() && rawXml[0] == '\uFEFF') rawXml.substring(1) else rawXml
        val factory = SAXParserFactory.newInstance().apply {
            isNamespaceAware = false
            isValidating = false
            setFeatureSafe("http://apache.org/xml/features/disallow-doctype-decl", true)
            setFeatureSafe("http://xml.org/sax/features/external-general-entities", false)
            setFeatureSafe("http://xml.org/sax/features/external-parameter-entities", false)
            setFeatureSafe("http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
        }
        val parser = factory.newSAXParser()
        parser.xmlReader.entityResolver = EntityResolver { _, _ -> InputSource(StringReader("")) }
        val handler = MetadataHandler()
        parser.parse(InputSource(StringReader(xml)), handler)
        return handler.build()
    }

    private fun SAXParserFactory.setFeatureSafe(feature: String, value: Boolean) {
        try {
            setFeature(feature, value)
        } catch (_: Exception) {
        }
    }

    private class MetadataHandler : DefaultHandler() {
        private val path = ArrayDeque<String>()
        private val textBuf = StringBuilder()

        private var release: String? = null
        private var latest: String? = null
        private val versions = mutableListOf<String>()
        private var snapshotTimestamp: String? = null
        private var snapshotBuildNumber: String? = null

        override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes?) {
            val tag = qName.orEmpty()
            path.addLast(tag)
            if (path.size == 1 && tag != "metadata") {
                throw IllegalArgumentException("Unexpected maven-metadata root element '<$tag>'; expected <metadata>")
            }
            textBuf.setLength(0)
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            textBuf.append(ch, start, length)
        }

        override fun endElement(uri: String?, localName: String?, qName: String?) {
            val text = textBuf.toString().trim()
            val joined = path.joinToString("/")
            when (joined) {
                "metadata/versioning/release" -> if (text.isNotEmpty()) release = text
                "metadata/versioning/latest" -> if (text.isNotEmpty()) latest = text
                "metadata/versioning/versions/version" -> if (text.isNotEmpty()) versions.add(text)
                "metadata/versioning/snapshot/timestamp" -> if (text.isNotEmpty()) snapshotTimestamp = text
                "metadata/versioning/snapshot/buildNumber" -> if (text.isNotEmpty()) snapshotBuildNumber = text
            }
            path.removeLastOrNull()
            textBuf.setLength(0)
        }

        fun build(): MavenMetadata = MavenMetadata(
            release = release,
            latest = latest,
            versions = versions,
            snapshotTimestamp = snapshotTimestamp,
            snapshotBuildNumber = snapshotBuildNumber
        )
    }
}
