#include "diag.h"

#include <stddef.h>

diag_t diag_from_wifi(int reason, bool associated)
{
    switch (reason) {
    case 2:    // AUTH_EXPIRE
    case 14:   // MIC_FAILURE
    case 15:   // 4WAY_HANDSHAKE_TIMEOUT
    case 202:  // AUTH_FAIL
    case 204:  // HANDSHAKE_TIMEOUT
        return DIAG_WIFI_AUTH;
    case 201:  // NO_AP_FOUND
    case 210:  // NO_AP_FOUND_W_COMPATIBLE_SECURITY
    case 211:  // NO_AP_FOUND_IN_AUTHMODE_THRESHOLD
    case 212:  // NO_AP_FOUND_IN_RSSI_THRESHOLD
        return DIAG_WIFI_NO_AP;
    default:
        return associated ? DIAG_WIFI_NO_IP : DIAG_WIFI_FAIL;
    }
}

diag_t diag_from_http(int status)
{
    if (status == 401 || status == 403) {
        return DIAG_HTTP_AUTH;
    }
    return status >= 500 ? DIAG_HTTP_SERVER : DIAG_HTTP_OTHER;
}

bool diag_needs_user(diag_t d)
{
    return d == DIAG_HTTP_AUTH || d == DIAG_CONFIG;
}

static const struct {
    const char *slug, *title, *l[4];
} T[DIAG_COUNT] = {
    [DIAG_NONE] = {"ok", "Tout va bien", {NULL}},
    [DIAG_WIFI_AUTH] = {"wifi-mdp", "Wi-Fi : accès refusé",
                        {"Mot de passe incorrect ?", "Maintenez la touche 8 s pour",
                         "refaire la configuration Wi-Fi.", NULL}},
    [DIAG_WIFI_NO_AP] = {"wifi-absent", "Wi-Fi introuvable",
                         {"Le réseau n'est pas visible.", "Box éteinte ou trop loin ?",
                          "Nom du réseau mal saisi ?", "Touche 8 s pour reconfigurer."}},
    [DIAG_WIFI_FAIL] = {"wifi-echec", "Wi-Fi : échec",
                        {"Connexion impossible.", "Rapprochez le cadre de la box.",
                         "Touche 8 s pour reconfigurer.", NULL}},
    [DIAG_WIFI_NO_IP] = {"wifi-dhcp", "Wi-Fi sans adresse",
                         {"Le cadre est connecté à la box", "mais n'a pas reçu d'adresse.",
                          "Redémarrez la box.", NULL}},
    [DIAG_DNS] = {"dns", "Internet injoignable",
                  {"Wi-Fi OK, mais le nom du", "serveur ne se résout pas.",
                   "La box a-t-elle internet ?", NULL}},
    [DIAG_CONNECT] = {"serveur-muet", "Serveur injoignable",
                      {"Wi-Fi OK, mais le serveur", "ne répond pas (ou certificat",
                       "refusé : heure incorrecte ?).", "Le serveur est-il démarré ?"}},
    [DIAG_HTTP_AUTH] = {"jeton", "Accès refusé",
                        {"Le jeton de ce cadre est", "refusé par le serveur.",
                         "Reflashez-le avec le bon", "jeton."}},
    [DIAG_HTTP_SERVER] = {"serveur-erreur", "Erreur du serveur",
                          {"Le serveur est en panne ou", "en cours de mise à jour.",
                           "Nouvel essai automatique.", NULL}},
    [DIAG_HTTP_OTHER] = {"reponse", "Réponse inattendue",
                         {"Le serveur n'a pas renvoyé", "d'image. L'adresse du serveur",
                          "est-elle correcte ?", NULL}},
    [DIAG_BAD_IMAGE] = {"image", "Image invalide",
                        {"L'image reçue est incomplète", "ou de mauvaise taille.",
                         "Nouvel essai automatique.", NULL}},
    [DIAG_CONFIG] = {"adresse", "Adresse refusée",
                     {"L'adresse du serveur doit", "commencer par https://",
                      "Reflashez le cadre.", NULL}},
};

const char *diag_slug(diag_t d) { return T[d < DIAG_COUNT ? d : DIAG_NONE].slug; }

const char *diag_text(diag_t d, const char *lines[4])
{
    int i = d < DIAG_COUNT ? d : DIAG_NONE;
    for (int k = 0; k < 4; k++) {
        lines[k] = T[i].l[k];
    }
    return T[i].title;
}
