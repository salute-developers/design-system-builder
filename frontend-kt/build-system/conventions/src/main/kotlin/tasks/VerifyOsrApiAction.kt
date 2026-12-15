package tasks

import org.gradle.api.Action
import org.gradle.api.Task
import org.gradle.process.ExecOperations
import org.jetbrains.intellij.platform.gradle.tasks.VerifyPluginTask
import java.io.File
import javax.inject.Inject

/** Task action retains only explicit values and an injected service, never a build-script instance. */
public abstract class VerifyOsrApiAction @Inject constructor(
    private val execOperations: ExecOperations,
    private val verifierScript: File,
    private val javapExecutable: String,
) : Action<Task> {
    override fun execute(task: Task) {
        val verifier = task as VerifyPluginTask
        verifier.ides.files.forEach { ide ->
            execOperations.exec {
                commandLine(
                    "python3", verifierScript.absolutePath,
                    "--ide", ide.absolutePath,
                    "--javap", javapExecutable,
                )
            }.assertNormalExitValue()
        }
    }
}
