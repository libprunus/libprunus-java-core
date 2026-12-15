package org.libprunus.json.fixture

final class HashCollisionFixture {

    static final String LOW_BLOCK = 'Aa'
    static final String HIGH_BLOCK = 'BB'

    private HashCollisionFixture() {}

    static List<String> collidingNames(int blockCount) {
        (0..<(1 << blockCount)).collect { int index ->
            (0..<blockCount).collect { int block -> (index >> block) & 1 ? HIGH_BLOCK : LOW_BLOCK }.join()
        }
    }

    static String objectText(List<String> names) {
        '{' + names.indexed().collect { int index, String name -> '"' + name + '":' + index }.join(',') + '}'
    }

    static int quadraticDuplicateScan(List<String> names) {
        String[] seen = new String[0]
        int duplicates = 0
        for (String name : names) {
            boolean found = false
            for (int index = 0; index < seen.length && !found; index++) {
                found = seen[index].equals(name)
            }
            if (found) {
                duplicates++
            } else {
                seen = Arrays.copyOf(seen, seen.length + 1)
                seen[seen.length - 1] = name
            }
        }
        duplicates
    }
}
