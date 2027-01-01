package io.github.ruanhuang.questruby

import org.junit.Assert.assertEquals
import org.junit.Test

class QuestRubyEngineTest {

    @Test
    fun rubyStringLiteralEscapesQuotesAndBackslashes() {
        assertEquals(
            "'/games/plain'",
            rubyStringLiteral("/games/plain"),
        )
        assertEquals(
            "'/games/it\\'s a \\\\ path'",
            rubyStringLiteral("/games/it's a \\ path"),
        )
        // Interpolation markers stay literal inside single quotes.
        assertEquals("'#{not_code}'", rubyStringLiteral("#{not_code}"))
    }
}
