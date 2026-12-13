#include "moonlight-common-c/src/Limelight-internal.h"

// Private queue marker, never sent as an ENet channel or input packet.
#define ASSIST_QUEUE_CHANNEL UINT8_MAX

int sendStreamAssistConfig(const unsigned char* fields, bool moreData);

static int sendQueuedInput(unsigned char* data, int length, uint8_t channel,
                           uint32_t flags, bool moreData) {
    if (channel == ASSIST_QUEUE_CHANNEL) {
        return sendStreamAssistConfig(data + sizeof(NV_INPUT_HEADER), moreData);
    }
    return sendInputPacketOnControlStream(data, length, channel, flags, moreData);
}

#define sendInputPacketOnControlStream sendQueuedInput
#include "moonlight-common-c/src/InputStream.c"
#undef sendInputPacketOnControlStream

// Queue all configuration changes so a delayed tap cannot restore old mic flags.
bool queueStreamAssistConfig(uint32_t flags, uint32_t tap) {
    if (!initialized || !encryptedControlStream) return false;
    uint32_t fields[] = { BE32(1), BE32(flags), BE32(tap) };
    PPACKET_HOLDER holder = allocatePacketHolder(0);
    if (!holder) return false;
    _Static_assert(sizeof(holder->packet) >= sizeof(NV_INPUT_HEADER) + sizeof(fields),
                   "Assist config must fit in an input queue entry");
    holder->channelId = ASSIST_QUEUE_CHANNEL;
    holder->enetPacketFlags = ENET_PACKET_FLAG_RELIABLE;
    holder->packet.header.size = BE32(sizeof(uint32_t) + sizeof(fields));
    holder->packet.header.magic = UINT32_MAX; // Never batch with real input.
    memcpy((unsigned char*)&holder->packet + sizeof(NV_INPUT_HEADER), fields, sizeof(fields));
    if (LbqOfferQueueItem(&packetQueue, holder, &holder->entry) == LBQ_SUCCESS) return true;
    freePacketHolder(holder);
    return false;
}
