package com.sparrowwallet.larkapp;

import com.beust.jcommander.ParameterException;
import com.sparrowwallet.larkapp.args.*;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class LarkCliTest {
    @Test
    public void splitsOnWhitespace() {
        assertEquals(List.of("--chain", "test", "enumerate"), LarkCli.splitArgs("  --chain\ttest   enumerate "));
        assertEquals(List.of(), LarkCli.splitArgs(""));
    }

    @Test
    public void preservesUnquotedHardenedPaths() {
        assertEquals(List.of("getxpub", "m/84'/0'"), LarkCli.splitArgs("getxpub m/84'/0'"));
        assertEquals(List.of("getxpub", "m/84'/0'/0'"), LarkCli.splitArgs("getxpub m/84'/0'/0'"));
        assertEquals(List.of("--desc", "wpkh([00000000/84'/0'/0']xpub/0/0)"), LarkCli.splitArgs("--desc wpkh([00000000/84'/0'/0']xpub/0/0)"));
    }

    @Test
    public void handlesQuotedArguments() {
        assertEquals(List.of("signmessage", "hello world", "m/84'/0'"), LarkCli.splitArgs("signmessage \"hello world\" \"m/84'/0'\""));
        assertEquals(List.of("signmessage", "it's", "m/84h"), LarkCli.splitArgs("signmessage \"it's\" m/84h"));
        assertEquals(List.of("say \"hi\"", ""), LarkCli.splitArgs("'say \"hi\"' ''"));
    }

    @Test
    public void preservesBackslashesAndAtSigns() {
        assertEquals(List.of("a\\b", "@file"), LarkCli.splitArgs("a\\b @file"));
    }

    @Test
    public void rejectsMalformedQuotes() {
        assertThrows(ParameterException.class, () -> LarkCli.splitArgs("signmessage \"open m/84h"));
        assertThrows(ParameterException.class, () -> LarkCli.splitArgs("\"hello\"world"));
    }

    @Test
    public void readsStdinWhenRequested() {
        assertTrue(isStdinRequested("--stdin"));
        assertTrue(isStdinRequested("--stdin", "enumerate"));
        assertTrue(isStdinRequested("--fingerprint", "00000000", "--chain", "test", "--debug", "--stdin"));
        assertTrue(isStdinRequested("-p", "pw", "--stdin"));
        assertTrue(isStdinRequested("-p", "--stdin"));
        assertTrue(isStdinRequested("--wallet-name", "--stdin", "--stdin"));
        assertTrue(isStdinRequested("--wallet-name", "--version", "--stdin"));
    }

    @Test
    public void doesNotReadStdinForHelpOrVersion() {
        assertFalse(isStdinRequested("--version", "--stdin"));
        assertFalse(isStdinRequested("--stdin", "--version"));
        assertFalse(isStdinRequested("--help", "--stdin"));
        assertFalse(isStdinRequested("--stdin", "-h"));
    }

    @Test
    public void ignoresStdinElsewhere() {
        assertFalse(isStdinRequested());
        assertFalse(isStdinRequested("enumerate"));
        assertFalse(isStdinRequested("--device-type", "trezor", "getxpub", "BAD", "--stdin"));
        assertFalse(isStdinRequested("signmessage", "--stdin", "m/0"));
        assertFalse(isStdinRequested("--wallet-name", "--stdin", "enumerate"));
        assertFalse(isStdinRequested("-p", "enumerate", "--stdin"));
        assertFalse(isStdinRequested("--wallet-name"));
        assertFalse(isStdinRequested("--", "--stdin"));
        assertFalse(isStdinRequested("unknown", "--stdin"));
    }

    private boolean isStdinRequested(String... argv) {
        return LarkCli.isStdinRequested(argv, List.of(new EnumerateCommand(), new GetXpubCommand(), new SignMessageCommand()));
    }
}
