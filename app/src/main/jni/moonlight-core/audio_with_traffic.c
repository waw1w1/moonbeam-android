#include "moonlight-common-c/src/Limelight-internal.h"

void countStreamBytes(int size);

static int receiveAudio(SOCKET s, char* data, int size, bool useSelect) {
    int received = recvUdpSocket(s, data, size, useSelect);
    countStreamBytes(received);
    return received;
}

// Observe each wire datagram before the audio queue drops or reconstructs shards.
#define recvUdpSocket receiveAudio
#include "moonlight-common-c/src/AudioStream.c"
