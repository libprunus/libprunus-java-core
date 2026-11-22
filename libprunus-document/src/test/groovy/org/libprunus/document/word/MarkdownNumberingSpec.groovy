package org.libprunus.document.word

import java.math.BigInteger
import org.apache.poi.xwpf.usermodel.XWPFAbstractNum
import org.apache.poi.xwpf.usermodel.XWPFDocument
import org.apache.poi.xwpf.usermodel.XWPFNum
import org.apache.poi.xwpf.usermodel.XWPFNumbering
import spock.lang.Specification

class MarkdownNumberingSpec extends Specification {

    private XWPFDocument document = new XWPFDocument()
    private MarkdownNumbering numbering = new MarkdownNumbering(document)

    def cleanup() {
        document.close()
    }

    private XWPFNum numberOf(BigInteger numberId) {
        document.numbering.getNum(numberId)
    }

    private XWPFAbstractNum abstractOf(BigInteger numberId) {
        document.numbering.getAbstractNum(numberOf(numberId).CTNum.abstractNumId.val)
    }

    def 'each list is a number of its own and the two kinds share one abstract numbering each'() {
        when:
        List<BigInteger> bullets = [numbering.bulletList(), numbering.bulletList(), numbering.bulletList()]
        List<BigInteger> ordered = [numbering.orderedList(new MarkdownNumbering.OrderedStart(0, 1)), numbering.orderedList(new MarkdownNumbering.OrderedStart(0, 1))]

        then:
        XWPFNumbering result = document.numbering
        verifyAll {
            (bullets + ordered).toSet().size() == 5
            result.nums.size() == 5
            result.abstractNums.size() == 2
            bullets.collect { abstractOf(it).CTAbstractNum.abstractNumId }.toSet().size() == 1
            ordered.collect { abstractOf(it).CTAbstractNum.abstractNumId }.toSet().size() == 1
            abstractOf(bullets[0]).CTAbstractNum.abstractNumId != abstractOf(ordered[0]).CTAbstractNum.abstractNumId
        }
    }

    def 'both abstract numberings define nine levels that step the indentation, one bullet and one decimal'() {
        given:
        BigInteger numberId = list == 'bullet' ? numbering.bulletList() : numbering.orderedList(new MarkdownNumbering.OrderedStart(0, 1))

        when:
        def levels = abstractOf(numberId).CTAbstractNum.lvlList

        then:
        verifyAll {
            levels.size() == MarkdownNumbering.LEVELS
            levels*.numFmt*.val*.toString().toSet() == [format] as Set
            levels*.ilvl == (0..<MarkdownNumbering.LEVELS).collect { BigInteger.valueOf(it) }
            levels*.PPr*.ind*.left == (1..MarkdownNumbering.LEVELS).collect { BigInteger.valueOf(it * MarkdownNumbering.INDENT_STEP_TWIPS) }
            levels*.start*.val.toSet() == [BigInteger.ONE] as Set
        }

        where:
        list     || format
        'bullet' || 'bullet'
        'ordered' || 'decimal'
    }

    def 'an ordered list that starts past one overrides the start of its own level and one that starts at one does not'() {
        when:
        BigInteger numberId = numbering.orderedList(new MarkdownNumbering.OrderedStart(level, start))

        then:
        List overrides = numberOf(numberId).CTNum.lvlOverrideList
        verifyAll {
            overrides*.ilvl == expectedLevels
            overrides*.startOverride*.val == expectedStarts
        }

        where:
        level | start || expectedLevels                 | expectedStarts
        0     | 1     || []                             | []
        0     | 3     || [BigInteger.ZERO]             | [BigInteger.valueOf(3)]
        2     | 7     || [BigInteger.valueOf(2)]       | [BigInteger.valueOf(7)]
    }

    def 'a bullet list never overrides a start'() {
        expect:
        numberOf(numbering.bulletList()).CTNum.lvlOverrideList.isEmpty()
    }

    def 'numbers continue after the highest number the document already has and abstract ids stay unique'() {
        given:
        XWPFNumbering existing = document.createNumbering()
        existing.addAbstractNum(new XWPFAbstractNum(org.openxmlformats.schemas.wordprocessingml.x2006.main.CTAbstractNum.Factory.newInstance().tap { abstractNumId = BigInteger.valueOf(4) }))
        existing.addNum(BigInteger.valueOf(4), BigInteger.valueOf(9))

        when:
        BigInteger first = numbering.bulletList()
        BigInteger second = numbering.orderedList(new MarkdownNumbering.OrderedStart(0, 1))

        then:
        verifyAll {
            first == BigInteger.valueOf(10)
            second == BigInteger.valueOf(11)
            existing.abstractNums*.CTAbstractNum*.abstractNumId.toSet().size() == 3
            abstractOf(first).CTAbstractNum.abstractNumId == BigInteger.valueOf(5)
            abstractOf(second).CTAbstractNum.abstractNumId == BigInteger.valueOf(6)
        }
    }
}
