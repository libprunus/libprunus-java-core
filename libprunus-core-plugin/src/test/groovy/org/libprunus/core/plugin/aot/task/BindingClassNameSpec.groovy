package org.libprunus.core.plugin.aot.task

import spock.lang.Specification

class BindingClassNameSpec extends Specification {

    def "stripOrNull returns null when input is null or blank across whitespace variants"() {
        expect:
        BindingClassName.stripOrNull(input) == null

        where:
        input << [null, "", " ", "  ", "\t", "\n", "\r\n", " \t \n ", "\u3000", "\u3000\u3000"]
    }

    def "stripOrNull strips leading and trailing whitespace and returns inner payload"() {
        expect:
        BindingClassName.stripOrNull(input) == expected

        where:
        input                       || expected
        "  org.example.Binding  "   || "org.example.Binding"
        "result\u3000"                  || "result"
        "\u3000result"                  || "result"
        "\u3000org.example.Binding\u3000"   || "org.example.Binding"
    }

    def "stripOrNull preserves internal whitespace within non-blank payload"() {
        expect:
        BindingClassName.stripOrNull("  org.example  Binding  ") == "org.example  Binding"
    }
}
