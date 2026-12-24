package com.aphrodite.feature.contacts

import com.aphrodite.core.database.entity.ContactEntity
import org.junit.Assert.assertEquals
import org.junit.Test

class CardDavCodecTest {

    @Test
    fun roundTripsVCard() {
        val entity = ContactEntity(
            id = "1",
            uid = "contact-uid-1",
            displayName = "Ada Lovelace",
            email = "ada@analytical.org",
            phone = "+44 1234 5678",
            organization = "Analytical Engine Co",
            title = "Mathematician",
            notes = "First programmer,\nlikes algorithms",
            createdAt = 1L,
            updatedAt = 2L,
        )

        val vcf = VCardCodec.serialize(entity)
        val parsed = VCardCodec.parseCards(vcf)
        assertEquals(1, parsed.size)
        val c = parsed.first()
        assertEquals("contact-uid-1", c.uid)
        assertEquals("Ada Lovelace", c.displayName)
        assertEquals("ada@analytical.org", c.email)
        assertEquals("+44 1234 5678", c.phone)
        assertEquals("Analytical Engine Co", c.organization)
        assertEquals("Mathematician", c.title)
        assertEquals("First programmer,\nlikes algorithms", c.notes)
    }

    @Test
    fun parsesFoldedVCardAndGroupedProperties() {
        val vcf = "BEGIN:VCARD\r\n" +
            "VERSION:3.0\r\n" +
            "UID:u-42\r\n" +
            "N:Hopper;Grace;;;\r\n" +
            "item1.EMAIL;TYPE=WORK:grace@navy.mil\r\n" +
            "NOTE:Compiler\r\n" +
            " pioneer\r\n" +
            "END:VCARD\r\n"

        val parsed = VCardCodec.parseCards(vcf)
        assertEquals(1, parsed.size)
        assertEquals("Grace Hopper", parsed[0].displayName)
        assertEquals("grace@navy.mil", parsed[0].email)
        assertEquals("Compilerpioneer", parsed[0].notes)
    }

    @Test
    fun parsesCardDavReportXml() {
        val xml = """
            <d:multistatus xmlns:d="DAV:" xmlns:card="urn:ietf:params:xml:ns:carddav">
              <d:response>
                <d:href>/dav/books/alice/c1.vcf</d:href>
                <d:propstat><d:prop>
                  <d:getetag>"abc123"</d:getetag>
                  <card:address-data>BEGIN:VCARD
FN:Alan Turing
EMAIL:alan@bletchley.uk
END:VCARD</card:address-data>
                </d:prop></d:propstat>
              </d:response>
            </d:multistatus>
        """.trimIndent()

        val objects = CardDavClient.parseAddressBookReportXml(xml, "https://cloud.example.com/dav/books/alice/")
        assertEquals(1, objects.size)
        assertEquals("abc123", objects[0].etag)
        assertEquals("https://cloud.example.com/dav/books/alice/c1.vcf", objects[0].href)
        val cards = VCardCodec.parseCards(objects[0].vcfData)
        assertEquals("Alan Turing", cards.first().displayName)
    }
}
