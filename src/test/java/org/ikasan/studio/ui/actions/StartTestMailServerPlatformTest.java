package org.ikasan.studio.ui.actions;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class StartTestMailServerPlatformTest {
    @Test
    void powerShellInvokesTheQuotedExecutable() {
        assertEquals("& 'C:\\Users\\O''Brien\\Mail Hog.exe' -smtp-bind-addr '127.0.0.1:2525'"
                        + " -api-bind-addr '127.0.0.1:8025' -ui-bind-addr '127.0.0.1:8025'",
                TestMailServerSupport.launchCommand("C:\\Users\\O'Brien\\Mail Hog.exe",
                        "\"C:\\Program Files\\PowerShell\\7\\PWSH.EXE\" -NoLogo", "127.0.0.1", 2525));
    }

    @Test
    void commandPromptUsesDoubleQuotes() {
        assertEquals("\"C:\\Test Tools\\MailHog.exe\" -smtp-bind-addr \"127.0.0.1:1025\""
                        + " -api-bind-addr 127.0.0.1:8025 -ui-bind-addr 127.0.0.1:8025",
                TestMailServerSupport.launchCommand("C:\\Test Tools\\MailHog.exe",
                        "C:\\Windows\\System32\\cmd.exe /d", "127.0.0.1", 1025));
    }

    @Test
    void unixShellQuotesPathsWithSpacesAndApostrophes() {
        assertEquals("'/tmp/O'\\''Brien/Mail Hog' -smtp-bind-addr '127.0.0.1:1025'"
                        + " -api-bind-addr 127.0.0.1:8025 -ui-bind-addr 127.0.0.1:8025",
                TestMailServerSupport.launchCommand("/tmp/O'Brien/Mail Hog", "/bin/bash -l", "127.0.0.1", 1025));
    }

    @Test
    void darwinUsesTheMacExecutableRatherThanMatchingWindows() throws Exception {
        assertEquals("MailHog_darwin_amd64", StartTestMailServerAction.mailHogAssetName("Darwin", "x86_64"));
        assertEquals("MailHog_darwin_amd64", StartTestMailServerAction.mailHogAssetName("Mac OS X", "aarch64"));
        assertEquals("MailHog_windows_amd64.exe", StartTestMailServerAction.mailHogAssetName("Windows 11", "amd64"));
        assertEquals("MailHog_linux_amd64", StartTestMailServerAction.mailHogAssetName("Linux", "amd64"));
    }
}
