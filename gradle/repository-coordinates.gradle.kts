import java.io.StringReader
import java.util.Properties

// Included builds do not read the repository's gradle.properties, which holds the one project version.
val repositoryProperties = Properties().apply {
    load(StringReader(providers.fileContents(layout.settingsDirectory.file("../gradle.properties")).asText.get()))
}
group = repositoryProperties.getProperty("group")
version = repositoryProperties.getProperty("version")
