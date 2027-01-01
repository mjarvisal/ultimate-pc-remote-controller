package eu.pulzargames.remote;
final class RetryPolicy {
    // Zero denotes a manual pairing operation, which must never be replayed.
    static int next(int failed){return failed>=1 && failed<3 ? failed+1 : 0;}
}
