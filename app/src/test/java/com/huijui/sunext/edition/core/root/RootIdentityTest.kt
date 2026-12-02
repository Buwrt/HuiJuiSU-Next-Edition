package com.huijui.sunext.edition.core.root

import org.junit.Assert.*
import org.junit.Test

class RootIdentityTest {
    @Test fun readsOneCompleteIdRecordWithOptionalNamesAndContext() {
        assertEquals(0, RootIdentity.uid("uid=0(root) gid=0(root) groups=0(root) context=u:r:su:s0\n"))
        assertEquals(10234, RootIdentity.uid("uid=10234 gid=10234 groups=9997,10234"))
        assertEquals(0, RootIdentity.uid("provider banner\nuid=0(root) gid=0(root)\n"))
    }

    @Test fun contradictoryOrRepeatedIdentityRecordsAreNotEvidence() {
        for (output in listOf("uid=0(root) gid=0(root)\nuid=10234 gid=10234",
            "uid=10234 gid=10234\nuid=0(root) gid=0(root)",
            "uid=0(root) gid=0(root)\nuid=0(root) gid=0(root)")) assertNull(RootIdentity.uid(output))
    }

    @Test fun incompleteEmbeddedOrMalformedRecordsAreNotEvidence() {
        for (output in listOf("", "warning: requested uid=0", "euid=0 gid=0", "uid=0", "uid=0(root) suffix",
            "uid=0(root gid=0", "uid=-1 gid=0", "uid=99999999999999 gid=0")) assertNull(RootIdentity.uid(output))
    }
}
