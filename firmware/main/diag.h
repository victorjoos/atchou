#pragma once

#include <stdbool.h>

// Why a wake cycle failed. Stored in NVS (one byte) so a screen is drawn only when the cause changes.
typedef enum {
    DIAG_NONE = 0,
    DIAG_WIFI_AUTH,    // router refused the credentials (wrong password)
    DIAG_WIFI_NO_AP,   // network not found
    DIAG_WIFI_FAIL,    // other Wi-Fi failure or timeout
    DIAG_WIFI_NO_IP,   // associated but no address from DHCP
    DIAG_DNS,          // Wi-Fi works but the server name does not resolve
    DIAG_CONNECT,      // server unreachable (or TLS/clock problem)
    DIAG_HTTP_AUTH,    // 401/403: wrong device token
    DIAG_HTTP_SERVER,  // 5xx
    DIAG_HTTP_OTHER,   // any other unexpected status (404: wrong URL)
    DIAG_BAD_IMAGE,    // truncated or wrongly sized image
    DIAG_CONFIG,       // server URL is not https://
    DIAG_COUNT,
} diag_t;

// `reason` is the last WIFI_REASON_* of the failed attempt, `associated` whether it joined the AP.
diag_t diag_from_wifi(int reason, bool associated);
diag_t diag_from_http(int status);

const char *diag_slug(diag_t d);
// Fills `lines` with up to 4 body lines (NULL when unused) and returns the title.
const char *diag_text(diag_t d, const char *lines[4]);
// True when retrying soon is pointless (the user has to act); the long sleep applies.
bool diag_needs_user(diag_t d);
