"""Public privacy policy (required by the Google Play Store), in French and English."""

from fastapi import APIRouter
from fastapi.responses import HTMLResponse

# Contact for privacy and deletion requests, shown on the page.
CONTACT_EMAIL = "victorjoosdtb@gmail.com"
UPDATED = {"fr": "18 décembre 2026", "en": "December 18, 2026"}

CSS = """
:root{--bg:#fff;--fg:#1f1b18;--muted:#675a52;--card:#f4f4f5;--accent:#b84a24;--teal:#276b5c}
@media (prefers-color-scheme:dark){:root{--bg:#1e1b19;--fg:#eae1db;--muted:#bfaea4;--card:#2b2623;--accent:#ffb59b;--teal:#8fd5c3}}
body{font-family:system-ui,sans-serif;max-width:40rem;margin:0 auto;padding:2.5rem 1.25rem 3rem;line-height:1.55;background:var(--bg);color:var(--fg)}
header{display:flex;align-items:center;gap:1rem}
header img{width:3rem;height:3rem}
h1{font-size:2rem;margin:0;line-height:1.1}
h2{font-size:1.2rem;margin:2.25rem 0 .5rem}
p,li{text-wrap:pretty}
li{margin:.4rem 0}
a{color:var(--accent);font-weight:600}
a:focus-visible{outline:3px solid var(--teal);outline-offset:3px}
.meta{color:var(--muted);font-size:.95rem}
.lang{margin:1rem 0 0}
.note{background:var(--card);border-radius:1rem;padding:1rem 1.25rem;margin-top:1.5rem}
footer{margin-top:3rem;color:var(--muted);font-size:.95rem}
"""

TEXTS = {
    "fr": {
        "title": "Politique de confidentialité",
        "switch": '<a href="/privacy?lang=en" hreflang="en" lang="en">Read in English</a>',
        "home": "Accueil",
        "updated": "Dernière mise à jour",
        "body": """
<p class="lead">Atchou est une application familiale : elle sert à envoyer des photos, des dessins et des messages sur le cadre photo de la famille. Elle n'est pas destinée au grand public : seules les personnes autorisées par la famille peuvent s'y connecter.</p>
<p>Le responsable du traitement est la personne qui héberge le service Atchou (voir « Contact » ci-dessous).</p>

<h2>Données que nous traitons</h2>
<ul>
<li><strong>Compte Google.</strong> À la connexion avec Google, le serveur reçoit votre adresse e-mail et votre nom, et vérifie que l'adresse figure sur la liste des personnes autorisées. L'adresse e-mail est conservée pour associer vos cadres et vos notifications ; vous restez connecté 30 jours grâce à un jeton signé. Votre mot de passe Google n'est jamais transmis à Atchou.</li>
<li><strong>Photos, dessins et textes.</strong> Les images que vous envoyez (prise de vue, galerie ou scan de dessin), le nom de l'auteur et l'expéditeur que vous saisissez, ainsi que les réglages d'affichage (recadrage, jour d'affichage, etc.) sont enregistrés sur le serveur pour être affichés sur le cadre et dans l'historique de l'application.</li>
<li><strong>Cadres photo.</strong> Chaque cadre est identifié par un jeton (conservé sous forme chiffrée) ; nous enregistrons son niveau de batterie, la date de sa dernière connexion, la photo affichée et l'heure de son prochain réveil.</li>
<li><strong>Notifications.</strong> Le jeton de notification de votre téléphone (Firebase Cloud Messaging) est associé à votre adresse e-mail, ainsi que l'historique des notifications envoyées (titre, texte, destinataire, date).</li>
<li><strong>Journaux techniques.</strong> Le serveur web enregistre pour chaque requête l'adresse IP, l'appareil/navigateur (user-agent), la page demandée et la date, pour la sécurité et le dépannage. Ces journaux tournent automatiquement (environ 50 Mo au maximum conservés).</li>
</ul>

<h2>Autorisations de l'application Android</h2>
<ul>
<li><strong>Appareil photo</strong> : pour photographier ou scanner un dessin. Vous pouvez la refuser et choisir une image dans la galerie.</li>
<li><strong>Notifications</strong> : pour vous prévenir, par exemple, qu'une image a été envoyée ou que la batterie du cadre est faible.</li>
<li><strong>Internet</strong> : pour communiquer avec le serveur Atchou.</li>
</ul>
<p>L'application n'utilise ni votre localisation, ni vos contacts, ni votre micro. Elle n'accède aux photos de la galerie que celles que vous choisissez vous-même.</p>

<h2>Qui y a accès</h2>
<p>Les images et les données sont accessibles aux membres de la famille autorisés et à l'administrateur du serveur. <strong>Il n'y a ni publicité, ni outil d'analyse ou de suivi, ni vente ou partage de données à des fins commerciales.</strong></p>

<h2>Prestataires tiers</h2>
<ul>
<li><strong>Google</strong> (Google Sign-In et Firebase Cloud Messaging) : authentification et envoi des notifications push. Le contenu d'une notification et le jeton de votre appareil transitent par Google. <a href="https://policies.google.com/privacy">Politique de confidentialité de Google</a>.</li>
<li><strong>Backblaze B2</strong> : stockage de sauvegardes chiffrées (restic) des données du serveur. Elles sont chiffrées avant l'envoi ; Backblaze ne peut pas les lire.</li>
<li><strong>Let's Encrypt</strong> : certificat HTTPS du site (aucune donnée personnelle des utilisateurs).</li>
</ul>

<h2>Sécurité et conservation</h2>
<p>Les échanges avec le serveur sont chiffrés (HTTPS). Les images et les données restent sur le serveur tant que vous ne les supprimez pas, ou que le compte n'est pas supprimé. Les sauvegardes chiffrées sont conservées 14 jours (quotidiennes), 8 semaines (hebdomadaires) et 12 mois (mensuelles), puis supprimées.</p>

<h2>Vos droits et suppression</h2>
<p>Vous pouvez à tout moment supprimer vos images depuis l'application. Vous pouvez aussi demander l'accès à vos données, leur correction ou la suppression de votre compte et de toutes les données associées (e-mail, images, jetons de notification) en écrivant à l'adresse ci-dessous ; nous répondons dans un délai d'un mois. Vous pouvez également désinstaller l'application et révoquer l'accès d'Atchou depuis votre compte Google. Si vous êtes dans l'Union européenne, vous pouvez introduire une réclamation auprès de votre autorité de protection des données (en Belgique : l'Autorité de protection des données).</p>

<h2>Enfants</h2>
<p>Atchou n'est pas destinée aux enfants de moins de 13 ans comme utilisateurs : les enfants de la famille peuvent voir des images sur le cadre, mais seuls des adultes autorisés se connectent à l'application.</p>

<h2>Modifications</h2>
<p>Cette politique peut évoluer ; la date de dernière mise à jour figure en haut de la page.</p>

<h2>Contact</h2>
<p>Pour toute question ou demande : <a href="mailto:{email}">{email}</a></p>
""",
    },
    "en": {
        "title": "Privacy policy",
        "switch": '<a href="/privacy" hreflang="fr" lang="fr">Lire en français</a>',
        "home": "Home",
        "updated": "Last updated",
        "body": """
<p class="lead">Atchou is a family app: it sends photos, drawings and messages to the family's photo frame. It is not a public service: only people the family has authorized can sign in.</p>
<p>The data controller is the person who hosts the Atchou service (see “Contact” below).</p>

<h2>Data we process</h2>
<ul>
<li><strong>Google account.</strong> When you sign in with Google, the server receives your email address and name and checks that the address is on the list of authorized people. Your email is kept to link your frames and notifications; you stay signed in for 30 days through a signed token. Your Google password is never sent to Atchou.</li>
<li><strong>Photos, drawings and text.</strong> The images you send (camera, gallery or drawing scan), the author and sender names you type, and display settings (crop, display day, etc.) are stored on the server to be shown on the frame and in the app's history.</li>
<li><strong>Photo frames.</strong> Each frame is identified by a token (stored hashed); we record its battery level, last connection time, the picture shown and its next wake-up time.</li>
<li><strong>Notifications.</strong> Your phone's notification token (Firebase Cloud Messaging) is stored with your email address, along with the history of notifications sent (title, text, recipient, date).</li>
<li><strong>Technical logs.</strong> The web server records, for each request, the IP address, device/browser (user agent), requested page and time, for security and troubleshooting. These logs rotate automatically (about 50 MB kept at most).</li>
</ul>

<h2>Android app permissions</h2>
<ul>
<li><strong>Camera</strong>: to photograph or scan a drawing. You can deny it and pick an image from your gallery instead.</li>
<li><strong>Notifications</strong>: to tell you, for example, that an image was sent or that the frame's battery is low.</li>
<li><strong>Internet</strong>: to talk to the Atchou server.</li>
</ul>
<p>The app does not use your location, contacts or microphone. It only reads gallery photos that you pick yourself.</p>

<h2>Who has access</h2>
<p>Images and data are accessible to authorized family members and the server administrator. <strong>There is no advertising, no analytics or tracking tool, and no sale or commercial sharing of data.</strong></p>

<h2>Third-party providers</h2>
<ul>
<li><strong>Google</strong> (Google Sign-In and Firebase Cloud Messaging): authentication and push notifications. A notification's content and your device token pass through Google. <a href="https://policies.google.com/privacy">Google's privacy policy</a>.</li>
<li><strong>Backblaze B2</strong>: storage of encrypted (restic) backups of the server data. They are encrypted before upload; Backblaze cannot read them.</li>
<li><strong>Let's Encrypt</strong>: the site's HTTPS certificate (no user personal data).</li>
</ul>

<h2>Security and retention</h2>
<p>Traffic with the server is encrypted (HTTPS). Images and data stay on the server until you delete them or your account is deleted. Encrypted backups are kept for 14 days (daily), 8 weeks (weekly) and 12 months (monthly), then deleted.</p>

<h2>Your rights and deletion</h2>
<p>You can delete your images from the app at any time. You can also request access to your data, its correction, or deletion of your account and all associated data (email, images, notification tokens) by writing to the address below; we reply within one month. You can also uninstall the app and revoke Atchou's access from your Google account. If you are in the European Union, you may lodge a complaint with your data protection authority (in Belgium: the Data Protection Authority).</p>

<h2>Children</h2>
<p>Atchou is not intended for children under 13 as users: children in the family may see images on the frame, but only authorized adults sign in to the app.</p>

<h2>Changes</h2>
<p>This policy may change; the last-updated date is shown at the top of the page.</p>

<h2>Contact</h2>
<p>For any question or request: <a href="mailto:{email}">{email}</a></p>
""",
    },
}


def render(lang: str) -> str:
    t = TEXTS[lang]
    body = t["body"].replace("{email}", CONTACT_EMAIL)
    return f"""<!doctype html>
<html lang="{lang}"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<meta name="color-scheme" content="light dark">
<title>Atchou – {t["title"]}</title>
<link rel="icon" href="/favicon.svg" type="image/svg+xml">
<link rel="icon" href="/favicon.ico" sizes="48x48">
<link rel="apple-touch-icon" href="/apple-touch-icon.png">
<style>{CSS}</style></head><body>
<header><img src="/favicon.svg" alt="" width="48" height="48"><h1>{t["title"]}</h1></header>
<p class="meta">Atchou · {t["updated"]} : {UPDATED[lang]}</p>
<p class="lang">{t["switch"]}</p>
{body}
<footer><a href="/">{t["home"]}</a></footer>
</body></html>"""


def make_router() -> APIRouter:
    router = APIRouter()

    @router.get("/privacy", response_class=HTMLResponse)
    def privacy(lang: str = "fr"):
        return render("en" if lang.lower().startswith("en") else "fr")

    return router
