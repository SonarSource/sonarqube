package org.sonar.build

import org.gradle.api.Project
import org.gradle.testfixtures.ProjectBuilder
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

import static org.sonar.build.QaFixtures.registry
import static org.sonar.build.QaFixtures.registryJson

class GenerateQaFilesTest {
  @TempDir
  File rootDir

  @Test
  void writes_the_files_generated_from_the_registry_and_makes_the_scripts_executable() {
    File registryFile = new File(rootDir, QaRegistry.PATH)
    registryFile.parentFile.mkdirs()
    registryFile.text = registryJson()
    new File(rootDir, '.github/ci-files/jobs-general.txt').text = 'STALE\n'
    Project project = ProjectBuilder.builder().withProjectDir(rootDir).build()
    GenerateQaFiles task = project.tasks.register('generateQaFiles', GenerateQaFiles).get()
    task.registryFile = registryFile
    task.rootDir = rootDir

    task.generate()

    registry().generatedFiles().each { String path, String content ->
      File file = new File(rootDir, path)
      assert file.text == content
      assert file.canExecute() == path.endsWith('.sh')
    }
  }
}
