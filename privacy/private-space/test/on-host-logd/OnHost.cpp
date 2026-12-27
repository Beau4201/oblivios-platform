// Stand-ins for what logd asks the device in the host run of its tests.

#include <cutils/sockets.h>

#include "LogPermissions.h"
#include "LogUtils.h"
#include "OnHost.h"

bool client_has_log_credentials = false;
uid_t calling_uid = 0;
int control_socket = -1;

bool clientHasLogCredentials(uid_t, gid_t, pid_t) {
    return client_has_log_credentials;
}

bool clientHasLogCredentials(SocketClient*) {
    return client_has_log_credentials;
}

bool clientIsExemptedFromUserConsent(SocketClient*) {
    return client_has_log_credentials;
}

int android_get_control_socket(const char*) {
    return control_socket;
}

int socket_local_server(const char*, int, int) {
    return -1;
}
