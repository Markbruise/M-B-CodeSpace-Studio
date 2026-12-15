package com.markbruise.codespace;

import android.os.Bundle;

interface IIsolatedExecutionProbe {
    Bundle inspectAppPrivatePath(String path);
    Bundle probeAppPrivateDirectoryWrite(String path);
}
