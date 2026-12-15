package com.markbruise.codespace;

import android.os.Bundle;
import android.os.ParcelFileDescriptor;

interface IIsolatedExecutionProbe {
    Bundle inspectAppPrivatePath(String path);
    Bundle probeAppPrivateDirectoryWrite(String path);
    Bundle consumeReadOnlyPipe(in ParcelFileDescriptor descriptor, int maximumBytes);
    Bundle writeBoundedPipe(in ParcelFileDescriptor descriptor, in byte[] payload, int maximumBytes);
    Bundle probePrivateWorkspaceCreation(String filesPath, String cachePath, String probeId);
}
