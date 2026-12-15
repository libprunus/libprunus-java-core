package org.libprunus.core.plugin.aot

import java.lang.module.ModuleDescriptor
import java.nio.ByteBuffer
import net.bytebuddy.ClassFileVersion
import net.bytebuddy.build.EntryPoint
import net.bytebuddy.build.Plugin
import net.bytebuddy.dynamic.scaffold.inline.MethodNameTransformer
import net.bytebuddy.jar.asm.Opcodes
import org.libprunus.core.plugin.aot.configuration.PrunusPluginConstants
import org.libprunus.core.plugin.aot.fixture.PackagedModuleFixture
import spock.lang.Specification
import spock.lang.TempDir

class AotModuleBindingIntegrationSpec extends Specification {

    private static final String MODULE_NAME = 'sample.deployer'
    private static final String SERVICE = PrunusPluginConstants.ABSTRACT_LOG_CONFIG_FQCN
    private static final String GENERATED_PROVIDER = 'sample.generated.ConfigProvider'
    private static final String DECLARED_PROVIDER = 'sample.deployer.ConfigProvider'

    @TempDir
    File directory

    def "Byte Buddy adds the generated provider and extends the package list of an open module"() {
        given:
        def original = PackagedModuleFixture.descriptor(MODULE_NAME, [:], ['sample.deployer'], Opcodes.ACC_OPEN)

        when:
        def descriptor = ModuleDescriptor.read(ByteBuffer.wrap(weave(original)))

        then:
        verifyAll {
            descriptor.name() == MODULE_NAME
            descriptor.isOpen()
            descriptor.packages().size() == 2
            descriptor.packages() == Set.of('sample.deployer', 'sample.generated')
            descriptor.provides().size() == 1
            descriptor.provides()*.service() == [SERVICE]
            descriptor.provides()*.providers() == [[GENERATED_PROVIDER]]
        }
    }

    def "Byte Buddy retains the original bytes when the module already declares a provider"() {
        given:
        def original = PackagedModuleFixture.descriptor(MODULE_NAME, [(SERVICE): [DECLARED_PROVIDER]], ['sample.deployer'])

        when:
        def woven = weave(original)

        then:
        Arrays.equals(woven, original)
    }

    private byte[] weave(byte[] descriptor) {
        def inputDir = new File(directory, 'input')
        assert inputDir.mkdir()
        def outputDir = new File(directory, 'output')
        assert outputDir.mkdir()
        def descriptorPath = PrunusPluginConstants.MODULE_DESCRIPTOR_PATH
        new File(inputDir, descriptorPath).bytes = descriptor
        Plugin.Factory dispatcher = { new AotClassFileDispatcher('', inputDir, [] as File[], GENERATED_PROVIDER) }
        Plugin.Engine.Default.of(EntryPoint.Default.REBASE, ClassFileVersion.JAVA_V21,
                new MethodNameTransformer.Suffixing('test'))
                .apply(new Plugin.Engine.Source.ForFolder(inputDir), new Plugin.Engine.Target.ForFolder(outputDir), [dispatcher])
        new File(outputDir, descriptorPath).bytes
    }
}
