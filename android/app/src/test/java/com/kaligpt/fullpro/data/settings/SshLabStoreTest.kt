package com.kaligpt.fullpro.data.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure-JVM validation of the SSH lab alias allowlist (no Android runtime). */
class SshLabStoreTest {

    @Test
    fun validAliasesAreSingleTokensFromSshConfig() {
        assertTrue(SshLabStore.validAlias("my-lab"))
        assertTrue(SshLabStore.validAlias("lab1.local"))
        assertTrue(SshLabStore.validAlias("a_b"))
        assertTrue(SshLabStore.validAlias("KaliLab"))
    }

    @Test
    fun invalidAliasesAreRefused() {
        // user@host pairs: auth config lives only in ~/.ssh/config, never here.
        assertFalse(SshLabStore.validAlias("root@10.10.10.5"))
        // shell metacharacters and whitespace
        assertFalse(SshLabStore.validAlias("lab;id"))
        assertFalse(SshLabStore.validAlias("lab lab"))
        assertFalse(SshLabStore.validAlias("lab`id`"))
        assertFalse(SshLabStore.validAlias("lab\$id"))
        assertFalse(SshLabStore.validAlias("lab|id"))
        // traversal-ish and empty inputs
        assertFalse(SshLabStore.validAlias("../escape"))
        assertFalse(SshLabStore.validAlias("-oProxyCommand=x"))
        assertFalse(SshLabStore.validAlias(""))
        assertFalse(SshLabStore.validAlias(" "))
    }
}
