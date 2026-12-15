import org.gradle.testfixtures.ProjectBuilder
import org.gradle.testfixtures.internal.ProjectBuilderImpl

def project = { File directory, String name, parent = null ->
    def builder = ProjectBuilder.builder().withProjectDir(directory).withName(name)
    if (parent != null) {
        builder.withParent(parent)
    }
    def project = builder.build()
    project.pluginManager.apply('java')
    project
}

[project: project,
    // ProjectBuilder exposes no public teardown for the project's services.
    stop: { ProjectBuilderImpl.stop(it) }]
