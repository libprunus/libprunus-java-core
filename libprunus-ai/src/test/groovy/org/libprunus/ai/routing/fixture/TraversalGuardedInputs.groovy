package org.libprunus.ai.routing.fixture

final class TraversalGuardedInputs {

    private TraversalGuardedInputs() {
    }

    static Set unreadableSet(int count) {
        new AbstractSet() {
            @Override
            int size() {
                count
            }

            @Override
            Iterator iterator() {
                throw new AssertionError('Oversized set was traversed')
            }
        }
    }

    static List unreadableList(int count) {
        new AbstractList() {
            @Override
            int size() {
                count
            }

            @Override
            Object get(int index) {
                throw new AssertionError('Oversized list was traversed')
            }
        }
    }

    static Map unreadableMap(int count) {
        new AbstractMap() {
            @Override
            int size() {
                count
            }

            @Override
            Set entrySet() {
                throw new AssertionError('Oversized map was traversed')
            }
        }
    }
}
