package org.libprunus.document.template.fixture

final class ControlCharacters {
    static final List<Integer> CODE_POINTS = (0..0x9F).findAll { Character.isISOControl(it as int) }.asImmutable()

    private ControlCharacters() {}
}
