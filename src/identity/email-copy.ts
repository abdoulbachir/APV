// Wording of the email screens of contract 0.8.0 (contract/email.md 14), English and French. The
// sentences the contract gives are used as written. The French goes through the owner's final
// translation review with the rest of the site.
import type { Locale } from '../api/generated/public-api';
import { typeset } from '../i18n/typography';

const en = {
  forgot: 'Forgot your password?',
  forgotTitle: 'Reset your password',
  forgotIntro: 'Enter the email address of your account. We will send a link to choose a new password.',
  forgotSubmit: 'Send the link',
  forgotSent: 'If an account exists for this address, we sent a link. It works for 30 minutes.',
  forgotAgain: 'Send another link',
  operatorReset: 'I have a one-time credential from the administrator',

  registerIntro: 'Choose a display name and a strong password. We will send a link to your email address to finish.',
  checkTitle: 'Check your email',
  checkBody: 'Open the link we sent and enter your password to finish. The link works for 24 hours.',
  resend: 'Send it again',
  resent: 'If a sign-up is waiting for this address, we sent a new link. It works for 24 hours.',
  resendTitle: 'Ask for a new link',
  resendIntro: 'Enter the email address you signed up with.',

  verifyTitle: 'Finish creating your account',
  verifyIntro: 'Enter the password you chose when you signed up.',
  verifySubmit: 'Create my account',

  resetTitle: 'Choose a new password',
  resetIntro: 'Choose a new password for your account. The link works for 30 minutes. Every device signed in to the account will be signed out.',
  resetSubmit: 'Save the new password',

  confirmTitle: 'Confirm your email address',
  confirmIntro: 'Press the button to confirm this address for your account.',
  confirmSubmit: 'Confirm the address',
  confirmed: 'Your email address is confirmed.',
  confirmedChanged: 'If you changed your address, every device was signed out: sign in with the new address.',

  optOutTitle: 'Stop gift emails',
  optOutIntro: 'Gift emails to this address will stop, for every gift, now and later. Your gifts are not affected, and nothing else changes.',
  optOutSubmit: 'Stop gift emails to this address',
  optOutDone: 'Done. We will not send gift emails to this address again.',

  linkMissing: 'This page needs the link from your email. Open the link from the email again.',
  linkDead: 'This link no longer works: it may have expired, been used, or been replaced by a newer one.',
  loginFailed: 'We could not sign you in. Check your email address and password. If you just signed up, open the link we sent you first.',

  // The account's email settings (email.md 6.3, 7).
  settings: 'Email settings',
  settingsIntro: 'Your address: {email}',
  verifiedNote: 'Confirmed.',
  unverifiedNote: 'Not confirmed yet. Gift emails go only to a confirmed address.',
  proofSubmit: 'Send me a confirmation link',
  proofSent: 'Open the link we sent to your address. It works for 24 hours.',
  giftsTitle: 'Gift emails',
  giftsLabel: 'Email me when one of my gifts is confirmed, not confirmed, refunded or corrected',
  giftsHint: 'Security emails, such as a password change, are always sent.',
  giftsSaved: 'Saved.',
  changeTitle: 'Change your email address',
  changeIntro: 'We will send a link to the new address. After you open it, every device is signed out and you sign in with the new address.',
  newEmail: 'New email address',
  currentPassword: 'Current password',
  changeSubmit: 'Send a link to the new address',
  changeSent: 'Open the link we sent to the new address. Until then, nothing changes.',
  sameAsCurrent: 'This is already your address.',
};
export type EmailCopy = typeof en;

const fr: EmailCopy = typeset({
  forgot: 'Mot de passe oublié ?',
  forgotTitle: 'Réinitialiser votre mot de passe',
  forgotIntro: 'Saisissez l’adresse e-mail de votre compte. Nous vous enverrons un lien pour choisir un nouveau mot de passe.',
  forgotSubmit: 'Envoyer le lien',
  forgotSent: 'Si un compte existe pour cette adresse, nous avons envoyé un lien. Il est valable 30 minutes.',
  forgotAgain: 'Envoyer un autre lien',
  operatorReset: 'J’ai un code d’accès à usage unique remis par l’administrateur',

  registerIntro: 'Choisissez un nom d’affichage et un mot de passe sécurisé. Nous enverrons un lien à votre adresse e-mail pour terminer.',
  checkTitle: 'Consultez vos e-mails',
  checkBody: 'Ouvrez le lien que nous avons envoyé et saisissez votre mot de passe pour terminer. Le lien est valable 24 heures.',
  resend: 'Renvoyer le lien',
  resent: 'Si une inscription attend pour cette adresse, nous avons envoyé un nouveau lien. Il est valable 24 heures.',
  resendTitle: 'Demander un nouveau lien',
  resendIntro: 'Saisissez l’adresse e-mail utilisée pour votre inscription.',

  verifyTitle: 'Terminer la création de votre compte',
  verifyIntro: 'Saisissez le mot de passe choisi lors de votre inscription.',
  verifySubmit: 'Créer mon compte',

  resetTitle: 'Choisir un nouveau mot de passe',
  resetIntro: 'Choisissez un nouveau mot de passe pour votre compte. Le lien est valable 30 minutes. Tous les appareils connectés au compte seront déconnectés.',
  resetSubmit: 'Enregistrer le nouveau mot de passe',

  confirmTitle: 'Confirmer votre adresse e-mail',
  confirmIntro: 'Appuyez sur le bouton pour confirmer cette adresse pour votre compte.',
  confirmSubmit: 'Confirmer l’adresse',
  confirmed: 'Votre adresse e-mail est confirmée.',
  confirmedChanged: 'Si vous avez changé d’adresse, tous les appareils ont été déconnectés : connectez-vous avec la nouvelle adresse.',

  optOutTitle: 'Ne plus recevoir d’e-mails sur les dons',
  optOutIntro: 'Les e-mails sur les dons envoyés à cette adresse s’arrêteront, pour tous les dons, maintenant et à l’avenir. Vos dons ne sont pas concernés et rien d’autre ne change.',
  optOutSubmit: 'Ne plus recevoir d’e-mails sur les dons à cette adresse',
  optOutDone: 'C’est fait. Nous n’enverrons plus d’e-mails sur les dons à cette adresse.',

  linkMissing: 'Cette page a besoin du lien reçu par e-mail. Ouvrez à nouveau le lien de l’e-mail.',
  linkDead: 'Ce lien ne fonctionne plus : il a peut-être expiré, déjà servi ou été remplacé par un lien plus récent.',
  loginFailed: 'La connexion a échoué. Vérifiez votre adresse e-mail et votre mot de passe. Si vous venez de vous inscrire, ouvrez d’abord le lien que nous vous avons envoyé.',

  settings: 'Paramètres e-mail',
  settingsIntro: 'Votre adresse : {email}',
  verifiedNote: 'Confirmée.',
  unverifiedNote: 'Pas encore confirmée. Les e-mails sur les dons ne sont envoyés qu’à une adresse confirmée.',
  proofSubmit: 'M’envoyer un lien de confirmation',
  proofSent: 'Ouvrez le lien que nous avons envoyé à votre adresse. Il est valable 24 heures.',
  giftsTitle: 'E-mails sur les dons',
  giftsLabel: 'M’écrire quand l’un de mes dons est confirmé, non confirmé, remboursé ou corrigé',
  giftsHint: 'Les e-mails de sécurité, comme un changement de mot de passe, sont toujours envoyés.',
  giftsSaved: 'Enregistré.',
  changeTitle: 'Changer votre adresse e-mail',
  changeIntro: 'Nous enverrons un lien à la nouvelle adresse. Une fois le lien ouvert, tous les appareils sont déconnectés et vous vous connectez avec la nouvelle adresse.',
  newEmail: 'Nouvelle adresse e-mail',
  currentPassword: 'Mot de passe actuel',
  changeSubmit: 'Envoyer un lien à la nouvelle adresse',
  changeSent: 'Ouvrez le lien que nous avons envoyé à la nouvelle adresse. D’ici là, rien ne change.',
  sameAsCurrent: 'C’est déjà votre adresse.',
});

export const emailCopy = (locale: Locale): EmailCopy => (locale === 'fr' ? fr : en);
