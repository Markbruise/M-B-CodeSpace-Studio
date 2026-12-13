package com.markbruise.codespace;

import android.os.Bundle;

interface ISecureExecutionService {
    Bundle createExecutionSession(
        String sessionId,
        String projectName,
        String capability,
        String workingDirectory,
        in Bundle limits
    );
    Bundle readProjectFile(String sessionId, String projectName, String relativePath);
    Bundle writeProjectFile(String sessionId, String projectName, String relativePath, String contents);
    void cancelExecutionSession(String sessionId);
    void cleanupExecutionSession(String sessionId);
    Bundle processStatus();
}
