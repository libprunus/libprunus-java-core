package org.libprunus.ai.batch

import static org.libprunus.ai.batch.fixture.BatchTestData.RESULT
import static org.libprunus.ai.batch.fixture.BatchTestData.VERSION
import static org.libprunus.ai.catalog.fixture.CatalogTestData.BATCH
import static org.libprunus.ai.catalog.fixture.CatalogTestData.identity
import static org.libprunus.ai.credential.fixture.FixtureWorkers.result
import static org.libprunus.ai.protocol.fixture.ProtocolTestData.model
import static org.libprunus.ai.request.fixture.RequestTestData.utf8

import java.util.concurrent.Callable
import org.libprunus.ai.batch.fixture.BatchTestData
import org.libprunus.ai.construction.ConstructionBounds
import org.libprunus.ai.credential.fixture.FixtureWorkers
import org.libprunus.ai.identity.BatchId
import org.libprunus.ai.identity.CustomId
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.RuleRefusal
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import org.libprunus.ai.protocol.BatchProtocol
import org.libprunus.ai.request.AnswerFormat
import org.libprunus.ai.schema.Strictness
import org.libprunus.core.bytes.Bytes
import org.libprunus.json.JsonString
import spock.lang.Specification

class BatchSnapshotSpec extends Specification {
    private static final String FILE_DIGEST_HEX = '000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f'
    private static final java.time.Instant CUTOFF = java.time.Instant.parse('2026-01-01T00:00:05Z')
    private static final JsonString SCHEMA = new JsonString('kite-schema')

    def "the manifest digest of a #shape member is the fixed value"() {
        given:
        def facts = [new BatchManifest.MemberFacts(new BatchMember(new CustomId('north'), 0),
            new BatchProtocol.MemberDecoding(format, 27), cutoff)]

        when:
        def manifest = BatchManifest.freeze(new BatchId('batch-17'),
            Bytes.copyOf(HexFormat.of().parseHex(FILE_DIGEST_HEX)), facts, 8, BATCH)

        then:
        HexFormat.of().formatHex(manifest.digest().toArray()) == expected

        where:
        shape                 | format                                              | cutoff                || expected
        'text'                | new AnswerFormat.Text()                             | Optional.empty()      || 'f9ebdb4b3262927692a2c2e101b63553a70b95ab9c3c8e62494e333e4ad04710'
        'JSON object'         | new AnswerFormat.JsonObject()                       | Optional.empty()      || 'ec4abcae1b06c8388f0d9972de95d004b4a7805352d26dec248ed22691a3bc56'
        'JSON text'           | new AnswerFormat.JsonText(SCHEMA)                   | Optional.empty()      || '74f8bff9727707894376f8a14675633230db281513513f08be37f1af9ebcb139'
        'relaxed JSON schema' | new AnswerFormat.JsonSchema(SCHEMA, Strictness.RELAXED) | Optional.empty()  || '445b0096f797d7fc9766ed09a08bae019fdf7d7e5b05c8aafa399c3459a223e7'
        'strict JSON schema'  | new AnswerFormat.JsonSchema(SCHEMA, Strictness.STRICT)  | Optional.of(CUTOFF) || '1a7a50514b4491544ae1bdf9d56c4bcf4a2f270b8b4bf18a955347d5cf8a9014'
    }

    def "the #family tags keep their published values and map back to the same constant"() {
        given:
        def constants = tags.values().toList()

        expect:
        !constants.empty
        constants.size() == values.size()
        constants*.tag() == values
        constants.every { tags.fromTag(it.tag()).is(it) }

        where:
        family          | tags                                  || values
        'answer format' | BatchSnapshotTags.FormatTag           || [1, 2, 3, 4]
        'strictness'    | BatchSnapshotTags.StrictnessTag       || [1, 2]
        'stage kind'    | BatchSnapshotTags.StageKindTag        || [1, 2]
        'object kind'   | BatchSnapshotTags.ObjectKindTag       || [1, 2, 3, 4]
        'locator'       | BatchSnapshotTags.LocatorTag          || [1, 2]
        'presence'      | BatchSnapshotTags.PresenceTag         || [0, 1]
    }

    def "the #family tags refuse the unknown value #tag"() {
        when:
        tags.fromTag(tag)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Batch snapshot envelope is malformed'

        where:
        [tags, tag] << [[BatchSnapshotTags.FormatTag, BatchSnapshotTags.StrictnessTag, BatchSnapshotTags.StageKindTag,
                         BatchSnapshotTags.ObjectKindTag, BatchSnapshotTags.LocatorTag, BatchSnapshotTags.PresenceTag],
                        [-1, 5, 255]].combinations()
        family = tags.simpleName
    }

    def 'cleanup snapshots retain each object kind and require the exact immutable receipt before restoration'() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def original = kind == BatchObjectKind.INPUT ? fixture.file().upload() : fixture.accepted().creation()
        def locator = new ObjectLocator.Immutable()
        def object = fixture.object(original, kind, 'exact-object', locator)
        def snapshot = client.saveCleanup(object)
        def attempted = []
        def observed = []
        def authority = [
            verified: { bytes, purpose ->
                attempted.add([bytes, purpose])
                bytes == snapshot && purpose == BatchRecoveryPurpose.CLEANUP
            },
            verifiedImmutable: { protocol, adapter, target ->
                observed.add(target)
                matching && target == object
            }
        ] as BatchRecoveryAuthority

        when:
        def result = client.restore(snapshot, authority)

        then:
        verifyAll {
            attempted == [[snapshot, BatchRecoveryPurpose.CLEANUP]]
            observed == [object]
            if (matching) {
                assert result instanceof BatchRestoration.Cleanup
                assert result.object() == object
                assert result.object().cleanupOnly()
            } else {
                assert result == new BatchRestoration.Refused()
            }
            fixture.peer.requests().empty
            fixture.authority.committedWrites().empty
        }

        cleanup:
        fixture?.close()

        where:
        [kind, matching] << [BatchObjectKind.values().toList(), [true, false]].combinations()
    }

    def "restore authorizes the exact saved bytes and purpose before returning the original lookup identity"() {
        given:
        def fixture = new BatchTestData()
        def stage = fixture.uploadStage()
        def client = fixture.open().batch()
        def observed = []
        BatchRecoveryAuthority authority = { bytes, purpose ->
            observed.add([bytes, purpose])
            authorized == purpose
        }

        when:
        def envelope = client.saveLookup(stage)
        def result = client.restore(envelope, authority)

        then:
        verifyAll {
            observed == [[envelope, BatchRecoveryPurpose.LOOKUP]]
            result == (authorized == BatchRecoveryPurpose.LOOKUP ?
                new BatchRestoration.Lookup(stage.fields().original()) : new BatchRestoration.Refused())
            fixture.peer.requests().empty
            fixture.authority.committedWrites().empty
        }

        cleanup:
        fixture?.close()

        where:
        authorized << [BatchRecoveryPurpose.LOOKUP, BatchRecoveryPurpose.UPLOADED_FILE]
    }

    def "restoring #purpose with a #locator.class.simpleName locator requires offline verification"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        BatchObject original
        Bytes snapshot
        if (purpose == BatchRecoveryPurpose.UPLOADED_FILE) {
            def file = fixture.file('17', Optional.empty(), locator)
            original = file.cleanupTarget()
            snapshot = client.saveUpload(file)
        } else {
            def batch = fixture.accepted()
            original = fixture.object(batch.creation(), BatchObjectKind.RESULT, RESULT, locator)
            snapshot = client.saveRead(fixture.read(batch, [object: original]))
        }
        def authorized = []
        def log = new RefusalLogCapture()

        when:
        def result = client.restore(snapshot, { bytes, requestedPurpose ->
            authorized.add([bytes, requestedPurpose])
            true
        })

        then:
        verifyAll {
            authorized.size() == 1
            if (!authorized.empty) {
                assert authorized.first()[0] == snapshot
                assert authorized.first()[1] == purpose
            }
            if (locator instanceof ObjectLocator.Immutable) {
                assert result == new BatchRestoration.Refused()
                log.assertRefusal(RefusalRule.BINDING.label(), 'batch snapshot envelope')
            } else if (purpose == BatchRecoveryPurpose.UPLOADED_FILE) {
                assert result instanceof BatchRestoration.Upload
                assert result.file().cleanupTarget() == original
            } else {
                assert result instanceof BatchRestoration.Read
                assert result.request().object() == original
            }
            fixture.authority.committedWrites().empty
            fixture.peer.requests().empty
        }

        cleanup:
        try {
            log?.close()
        } finally {
            fixture?.close()
        }

        where:
        [purpose, locator] << [[BatchRecoveryPurpose.UPLOADED_FILE, BatchRecoveryPurpose.RETRIEVAL],
            [new ObjectLocator.Versioned(new ObjectVersion(VERSION)), new ObjectLocator.Immutable()]].combinations()
    }

    def "restoration requires an immutable receipt for this provider and exact original object"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def file = fixture.file('17', Optional.empty(), new ObjectLocator.Immutable())
        def other = fixture.file('18', Optional.empty(), new ObjectLocator.Immutable())
        def snapshot = client.saveUpload(file)
        def proof = matching ? file.cleanupTarget() : other.cleanupTarget()
        def authority = [
            verified: { bytes, purpose -> bytes == snapshot && purpose == BatchRecoveryPurpose.UPLOADED_FILE },
            verifiedImmutable: { protocol, adapter, object ->
                protocol == fixture.registration.model().protocol() &&
                    adapter == org.libprunus.ai.protocol.fixture.ProtocolTestData.ADAPTER && object == proof
            }
        ] as BatchRecoveryAuthority

        when:
        def restored = client.restore(snapshot, authority)

        then:
        if (matching) {
            assert restored instanceof BatchRestoration.Upload
            assert restored.file().cleanupTarget() == proof
        } else {
            assert restored instanceof BatchRestoration.Refused
        }
        fixture.peer.requests().empty
        fixture.authority.committedWrites().empty

        cleanup:
        fixture?.close()

        where:
        matching << [true, false]
    }

    def "changing one valid original binding refuses restore after bounded parsing"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def other = new BatchTestData(model: model(identity: identity('kite', 'different-descriptor')))
        def pinnedClient = other.open().batch()
        def foreignStage = other.uploadStage()
        def authorized = []

        when:
        def snapshot = pinnedClient.saveLookup(foreignStage)
        def result = client.restore(snapshot, { bytes, purpose ->
            authorized.add([bytes, purpose])
            true
        })

        then:
        result == new BatchRestoration.Refused()
        authorized == [[snapshot, BatchRecoveryPurpose.LOOKUP]]
        fixture.peer.requests().empty
        fixture.authority.committedWrites().empty

        cleanup:
        try {
            other?.close()
        } finally {
            fixture?.close()
        }
    }

    def "a #scenario envelope cannot restore a usable original value"() {
        given:
        def fixture = new BatchTestData(bounds: ConstructionBounds.builder().batchSnapshotBytes(32).build())
        def client = fixture.open().batch()
        def authorized = []

        when:
        def result = client.restore(utf8(envelope), { bytes, purpose ->
            authorized.add([bytes, purpose])
            true
        })

        then:
        result == new BatchRestoration.Refused()
        authorized.empty
        fixture.peer.requests().empty

        cleanup:
        fixture?.close()

        where:
        scenario    | envelope
        'malformed' | '{'
        'overbound' | 'x' * 33
    }

    def "restore refuses #defect with the #expectedSubject diagnostic before authorizing"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def snapshot = Bytes.copyOf(HexFormat.of().parseHex(envelopeHex))
        def consultedPurposes = []
        BatchRecoveryAuthority authority = { bytes, purpose ->
            consultedPurposes.add(purpose)
            true
        }
        def log = new RefusalLogCapture()

        when:
        def result = client.restore(snapshot, authority)

        then:
        verifyAll {
            result == new BatchRestoration.Refused()
            consultedPurposes.empty
            fixture.peer.requests().empty
        }
        log.assertRefusal(expectedRule.label(), expectedSubject)

        cleanup:
        try {
            log?.close()
        } finally {
            fixture?.close()
        }

        where:
        defect                         | envelopeHex                || expectedRule                 | expectedSubject
        'an unsupported version'      | '504241540002ff00000001a5' || RefusalRule.FORMAT            | 'batch snapshot version'
        'a mismatched payload length' | '504241540002ff00000002a5' || RefusalRule.CONTAINER_FORMAT | 'batch snapshot envelope'
    }

    def "the configured snapshot byte cap treats the same valid envelope correctly at #limit"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def stage = fixture.uploadStage()
        def checked = []

        when:
        def snapshot = client.saveLookup(stage)
        def cap = ConstructionBounds.builder().batchSnapshotBytes(snapshot.size() + difference).build()
        def fresh = fixture.open(true, cap).batch()
        def result = fresh.restore(snapshot, { bytes, purpose ->
            checked.add([bytes, purpose])
            true
        })

        then:
        verifyAll {
            if (difference < 0) {
                assert checked.empty
                assert result == new BatchRestoration.Refused()
            } else {
                assert checked == [[snapshot, BatchRecoveryPurpose.LOOKUP]]
                assert result == new BatchRestoration.Lookup(stage.fields().original())
            }
            fixture.authority.committedWrites().empty
            fixture.peer.requests().empty
        }

        cleanup:
        fixture?.close()

        where:
        limit          | difference
        'one below'    | -1
        'equal'        | 0
        'one above'    | 1
    }

    def "a worker refusal for malformed snapshot text leaves the diagnostic free of the body marker"() {
        given:
        def fixture = new BatchTestData()
        def client = fixture.open().batch()
        def marker = 'snapshot-body-probe-quartz'
        def supplied = utf8('{"fixture":"' + marker + '"')
        def log = RefusalLogCapture.includingCaseWorkers(RuleRefusal)
        def workers = new FixtureWorkers()
        def invocations = []

        when:
        def refused = result(workers.start('restore malformed batch snapshot', {
            client.restore(supplied, { bytes, purpose ->
                invocations.add(purpose)
                true
            })
        } as Callable))

        then:
        verifyAll {
            refused == new BatchRestoration.Refused()
            !log.events.empty
            log.events.every { it.throwableProxy == null }
            !refused.toString().contains(marker)
            invocations.empty
            fixture.peer.requests().empty
        }
        log.assertProbeAbsent(marker)

        cleanup:
        try {
            workers?.close()
        } finally {
            try {
                log?.close()
            } finally {
                fixture?.close()
            }
        }
    }
}
