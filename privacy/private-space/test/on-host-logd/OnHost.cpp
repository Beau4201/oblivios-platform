// Stand-ins for what logd asks the device in the host run of its tests.

#include <cutils/sockets.h>

#include "LogPermissions.h"
#include "LogUtils.h"
#include "OnHost.h"

bool client_has_log_credentials = false;

bool clientHasLogCredentials(uid_t, gid_t, pid_t) {
    return client_has_log_credentials;
}

bool clientHasLogCredentials(SocketClient*) {
    return client_has_log_credentials;
}

bool clientIsExemptedFromUserConsent(SocketClient*) {
    return client_has_log_credentials;
}

// The tests hand each command listener a client of their own: no socket of init is there.
int android_get_control_socket(const char*) {
    return -1;
}

int socket_local_server(const char*, int, int) {
    return -1;
}
