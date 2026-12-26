package github.scarsz.discordsrv.test;

import github.scarsz.discordsrv.hooks.chat.VentureChatThreads;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

public class VentureChatThreadsTest {

    @Test
    public void findQuote() {
        String content = ">>> -# ┌ 服主｜RiceChen\\_: a: b\n123";
        Assertions.assertArrayEquals(new String[]{"服主｜RiceChen\\_", "a: b"}, VentureChatThreads.findQuote(content, "-# ┌ %sender%: %message%"));
        Assertions.assertNull(VentureChatThreads.findQuote(">>> 123", "-# ┌ %sender%: %message%"));
    }

    @Test
    public void threadName() {
        Assertions.assertEquals("a・收鑽石，一組 64", VentureChatThreads.threadName("a", ">>> 收鑽石\n一組 64"));
        Assertions.assertEquals("a・賣 [鑽石劍]", VentureChatThreads.threadName("a", ">>> 賣 \\[鑽石劍]<ICD=12\\>"));
        Assertions.assertEquals("a・:a0_rice: 收", VentureChatThreads.threadName("a", ">>> <a:a0_rice:123> 收"));
        Assertions.assertEquals("a・123456789012345...", VentureChatThreads.threadName("a", ">>> 1234567890123456"));
        Assertions.assertEquals("a・[無文字內容]", VentureChatThreads.threadName("a", ">>> "));
    }

}
