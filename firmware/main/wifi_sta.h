#pragma once

#include <stdbool.h>

#include "esp_err.h"

esp_err_t wifi_sta_connect(const char *ssid, const char *pass, int timeout_ms);
// Last WIFI_REASON_* of a failed attempt (0 if none) and whether the AP was joined.
int wifi_sta_last_reason(void);
bool wifi_sta_associated(void);
// Best-effort SNTP; true when the system clock was set from the network.
bool wifi_sta_sync_time(int timeout_ms);
void wifi_sta_stop(void);
