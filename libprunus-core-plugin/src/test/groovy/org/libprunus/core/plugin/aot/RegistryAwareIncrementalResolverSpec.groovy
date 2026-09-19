package org.libprunus.core.plugin.aot

import org.gradle.api.logging.Logger
import org.gradle.api.provider.Property
import org.gradle.testfixtures.ProjectBuilder
import org.gradle.work.ChangeType
import org.gradle.work.FileChange
import spock.lang.Specification
import spock.lang.TempDir

class RegistryAwareIncrementalResolverSpec extends Specification {

    @TempDir
    File tempDir

    Logger logger = Stub(Logger)
    Property<String> registryClass = ProjectBuilder.builder().build().objects.property(String)

    def "resolves the registry name per execution so a late-set registry still triggers a full reweave"() {
        given: "a resolver built while the registry property is still unset"
        def subject = new RegistryAwareIncrementalResolver(registryClass)
        def sourceRoot = sourceTreeWith('sample/AppRegistry.class', 'sample/Routed.class')

        when: "the registry is set only after construction, then the registry file changes"
        registryClass.set('sample.AppRegistry')
        def result = subject.apply(logger, [modified('sample/AppRegistry.class', sourceRoot)], sourceRoot, target(), [])

        then:
        result.collect { it.name }.toSet() == ['AppRegistry.class', 'Routed.class'] as Set
    }

    def "returns only the changed files when the registry is untouched"() {
        given:
        registryClass.set('sample.AppRegistry')
        def subject = new RegistryAwareIncrementalResolver(registryClass)
        def sourceRoot = sourceTreeWith('sample/AppRegistry.class', 'sample/Routed.class', 'sample/Other.class')

        when:
        def result = subject.apply(logger, [modified('sample/Routed.class', sourceRoot)], sourceRoot, target(), [])

        then:
        result.collect { it.name } == ['Routed.class']
    }

    def "deletes the target of a REMOVED source even while returning every file"() {
        given:
        registryClass.set('sample.AppRegistry')
        def subject = new RegistryAwareIncrementalResolver(registryClass)
        def sourceRoot = sourceTreeWith('sample/AppRegistry.class')
        def targetRoot = target()
        def staleTarget = new File(targetRoot, 'sample/Gone.class')
        staleTarget.parentFile.mkdirs()
        staleTarget.text = 'stale'

        when: "the registry changed and an unrelated source was removed in the same batch"
        def result = subject.apply(
                logger,
                [modified('sample/AppRegistry.class', sourceRoot), removed('sample/Gone.class', sourceRoot)],
                sourceRoot,
                targetRoot,
                [])

        then:
        !staleTarget.exists()
        result.collect { it.name } == ['AppRegistry.class']
    }

    def "survives a change iterable that can only be traversed once"() {
        given:
        registryClass.set('sample.AppRegistry')
        def subject = new RegistryAwareIncrementalResolver(registryClass)
        def sourceRoot = sourceTreeWith('sample/Routed.class')

        when:
        def result = subject.apply(
                logger, onceOnly([modified('sample/Routed.class', sourceRoot)]), sourceRoot, target(), [])

        then:
        result.collect { it.name } == ['Routed.class']
    }

    def "returns every regular file under a nested source root, never a directory"() {
        given:
        registryClass.set('sample.AppRegistry')
        def subject = new RegistryAwareIncrementalResolver(registryClass)
        def sourceRoot = sourceTreeWith('sample/AppRegistry.class', 'sample/deep/Nested.class', 'sample/deep/notes.txt')

        when:
        def result = subject.apply(logger, [modified('sample/AppRegistry.class', sourceRoot)], sourceRoot, target(), [])

        then:
        result.collect { it.name }.toSet() == ['AppRegistry.class', 'Nested.class', 'notes.txt'] as Set
        result.every { it.isFile() }
    }

    def "never forces a full reweave when the registry name is blank"() {
        given:
        def subject = new RegistryAwareIncrementalResolver(registryClass)
        def sourceRoot = sourceTreeWith('sample/Routed.class', '.class')

        when: "a change whose normalized path equals the degenerate sentinel"
        def result = subject.apply(logger, [modified('.class', sourceRoot)], sourceRoot, target(), [])

        then:
        result.collect { it.name } == ['.class']
    }

    def "matches the registry path exactly, not by prefix or simple name"() {
        given:
        registryClass.set('sample.AppRegistry')
        def subject = new RegistryAwareIncrementalResolver(registryClass)
        def sourceRoot = sourceTreeWith('sample/AppRegistry.class', 'sample/Routed.class', changedPath)

        when:
        def result = subject.apply(logger, [modified(changedPath, sourceRoot)], sourceRoot, target(), [])

        then:
        result.size() == 1

        where:
        changedPath << ['sample/AppRegistryOther.class', 'other/AppRegistry.class']
    }

    def "returns an empty list instead of throwing when the source root is not a usable directory"() {
        given:
        registryClass.set('sample.AppRegistry')
        def subject = new RegistryAwareIncrementalResolver(registryClass)
        def sourceRoot = new File(tempDir, rootKind)
        materialize(sourceRoot)

        when:
        def result = subject.apply(logger, [modified('sample/AppRegistry.class', sourceRoot)], sourceRoot, target(), [])

        then:
        result.isEmpty()
        noExceptionThrown()

        where:
        rootKind | materialize
        'absent' | { File root -> }
        'plain'  | { File root -> root.text = 'not a directory' }
    }

    private File sourceTreeWith(String... relativePaths) {
        def root = new File(tempDir, "source-${System.nanoTime()}")
        relativePaths.each { relativePath ->
            def file = new File(root, relativePath)
            file.parentFile.mkdirs()
            file.text = relativePath
        }
        root
    }

    private File target() {
        new File(tempDir, "target-${System.nanoTime()}").tap { mkdirs() }
    }

    private FileChange modified(String normalizedPath, File sourceRoot) {
        change(normalizedPath, sourceRoot, ChangeType.MODIFIED)
    }

    private FileChange removed(String normalizedPath, File sourceRoot) {
        change(normalizedPath, sourceRoot, ChangeType.REMOVED)
    }

    private FileChange change(String normalizedPath, File sourceRoot, ChangeType changeType) {
        Stub(FileChange) {
            getNormalizedPath() >> normalizedPath
            getFile() >> new File(sourceRoot, normalizedPath)
            getChangeType() >> changeType
        }
    }

    private static Iterable<FileChange> onceOnly(List<FileChange> changes) {
        boolean consumed = false
        new Iterable<FileChange>() {
            @Override
            Iterator<FileChange> iterator() {
                if (consumed) {
                    throw new IllegalStateException('the change iterable was traversed twice')
                }
                consumed = true
                changes.iterator()
            }
        }
    }
}
