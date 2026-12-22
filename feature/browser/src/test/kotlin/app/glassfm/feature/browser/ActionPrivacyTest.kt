package app.glassfm.feature.browser

import app.glassfm.core.archive.ArchiveFormat
import app.glassfm.core.archive.CompressionLevel
import app.glassfm.core.fs.Answer
import app.glassfm.core.fs.Choice
import org.junit.Assert.assertFalse
import org.junit.Test

class ActionPrivacyTest {
    @Test
    fun `diagnostic strings do not include archive passwords`() {
        val secret = "пароль для проверки"
        val actions = listOf(
            WsAction.Compress(listOf("/a"), "архив", ArchiveFormat.ZIP, CompressionLevel.NORMAL, secret),
            WsAction.ArchivePassword("/a.zip", secret),
            WsAction.AnswerPrompt(2, 12, Answer(Choice.OK, password = secret)),
        )
        for (action in actions) assertFalse(action.toString().contains(secret))
    }
}
