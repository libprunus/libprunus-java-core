package org.libprunus.document.word.markdown.content;

import java.math.BigInteger;
import org.apache.poi.xwpf.usermodel.XWPFAbstractNum;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFNum;
import org.apache.poi.xwpf.usermodel.XWPFNumbering;
import org.jspecify.annotations.Nullable;
import org.libprunus.document.rendering.MarkdownLimits;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTAbstractNum;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTInd;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTLvl;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTNum;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTNumLvl;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STJc;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STMultiLevelType;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STNumberFormat;

final class MarkdownNumbering {
    static final int INDENT_STEP_TWIPS = 720;
    private static final int HANGING_TWIPS = 360;
    private static final String BULLET_TEXT = "•";

    record OrderedStart(int level, int number) {}

    static int indentTwips(int steps) {
        return steps * INDENT_STEP_TWIPS;
    }

    private enum Kind {
        BULLET(STNumberFormat.BULLET),
        DECIMAL(STNumberFormat.DECIMAL);

        private final STNumberFormat.Enum format;

        Kind(STNumberFormat.Enum format) {
            this.format = format;
        }

        String levelText(int level) {
            return switch (this) {
                case BULLET -> BULLET_TEXT;
                case DECIMAL -> "%" + (level + 1) + ".";
            };
        }
    }

    private final XWPFDocument document;
    private final @Nullable BigInteger[] abstractIds = new BigInteger[Kind.values().length];
    private @Nullable BigInteger lastNumberId;

    MarkdownNumbering(XWPFDocument document) {
        this.document = document;
    }

    BigInteger bulletList() {
        return newList(Kind.BULLET);
    }

    BigInteger orderedList(OrderedStart start) {
        BigInteger numberId = newList(Kind.DECIMAL);
        if (start.number() != 1) {
            XWPFNum number = document.createNumbering().getNum(numberId);
            CTNum definition = number.getCTNum();
            CTNumLvl override = definition.addNewLvlOverride();
            override.setIlvl(BigInteger.valueOf(start.level()));
            override.addNewStartOverride().setVal(BigInteger.valueOf(start.number()));
        }
        return numberId;
    }

    private BigInteger newList(Kind kind) {
        XWPFNumbering numbering = document.createNumbering();
        BigInteger abstractId = abstractId(kind, numbering);
        BigInteger numberId = nextNumberId(numbering);
        numbering.addNum(abstractId, numberId);
        return numberId;
    }

    private BigInteger nextNumberId(XWPFNumbering numbering) {
        BigInteger last = lastNumberId;
        if (last == null) {
            last = BigInteger.ZERO;
            for (XWPFNum number : numbering.getNums()) {
                last = last.max(number.getCTNum().getNumId());
            }
        }
        BigInteger next = last.add(BigInteger.ONE);
        lastNumberId = next;
        return next;
    }

    private BigInteger abstractId(Kind kind, XWPFNumbering numbering) {
        BigInteger id = abstractIds[kind.ordinal()];
        if (id == null) {
            id = numbering.addAbstractNum(new XWPFAbstractNum(definition(kind, nextAbstractId(numbering))));
            abstractIds[kind.ordinal()] = id;
        }
        return id;
    }

    private static BigInteger nextAbstractId(XWPFNumbering numbering) {
        BigInteger last = BigInteger.ZERO;
        for (XWPFAbstractNum abstractNumber : numbering.getAbstractNums()) {
            last = last.max(abstractNumber.getAbstractNum().getAbstractNumId());
        }
        return last.add(BigInteger.ONE);
    }

    private static CTAbstractNum definition(Kind kind, BigInteger id) {
        CTAbstractNum definition = CTAbstractNum.Factory.newInstance();
        definition.setAbstractNumId(id);
        definition.addNewMultiLevelType().setVal(STMultiLevelType.HYBRID_MULTILEVEL);
        for (int level = 0; level < MarkdownLimits.LIST_DEPTH; level++) {
            CTLvl levelDefinition = definition.addNewLvl();
            levelDefinition.setIlvl(BigInteger.valueOf(level));
            levelDefinition.addNewStart().setVal(BigInteger.ONE);
            levelDefinition.addNewNumFmt().setVal(kind.format);
            levelDefinition.addNewLvlText().setVal(kind.levelText(level));
            levelDefinition.addNewLvlJc().setVal(STJc.LEFT);
            CTInd indentation = levelDefinition.addNewPPr().addNewInd();
            indentation.setLeft(BigInteger.valueOf(indentTwips(level + 1)));
            indentation.setHanging(BigInteger.valueOf(HANGING_TWIPS));
        }
        return definition;
    }
}
