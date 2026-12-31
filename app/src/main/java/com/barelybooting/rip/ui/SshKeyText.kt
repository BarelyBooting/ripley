package com.barelybooting.rip.ui

import com.barelybooting.rip.sshkey.KeyFileProblem
import com.barelybooting.rip.sshkey.SshKeyNotice

/** Words of the SSH key screens (#11), for the tests and the user guide. */
object SshKeyText {
    const val TOGGLE = "Log in with my SSH key"
    const val TOGGLE_NOTE =
        "The key is offered only after you trust the server's key. If the server wants a password too, type it under Advanced."
    const val NO_KEY_YET = "There is no SSH key in RIPley yet. Create or import one first."
    const val MANAGE = "Manage SSH key"

    /** On the board's card in the home list. */
    const val CARD = "SSH key"

    const val TITLE = "My SSH key"
    const val EXPLAIN =
        "RIPley keeps one SSH key and uses it for the boards you choose. The private key is encrypted on this phone " +
            "and is never shown, copied or backed up. If you uninstall RIPley or change phones, create a new key and " +
            "give the boards its public key."
    const val NONE = "No key yet."
    const val LOADING = "Reading…"
    const val TYPE = "Type: Ed25519"
    const val FINGERPRINT = "SHA-256 fingerprint"
    const val PUBLIC_KEY = "Public key"
    const val PUBLIC_NOTE = "Give this line to the board's sysop, or add it to your account on the server. It is not a secret."
    const val CREATE = "Create a key"
    const val IMPORT = "Import a key file"
    const val IMPORT_NOTE =
        "Import takes an Ed25519 private key file from ssh-keygen. RIPley reads it once and does not change it, so " +
            "delete the copy on this phone yourself if you no longer need it."
    const val SHARE = "Share public key"
    const val SHARE_FAILED = "No app on this phone can take the public key."
    const val DELETE = "Delete key"
    const val DELETE_TITLE = "Delete your SSH key?"
    const val DELETE_BODY =
        "RIPley cannot bring it back. Boards that log in with this key will refuse you until you give them a new " +
            "public key or go back to a password."
    const val CANCEL = "Cancel"
    const val CLOSE = "Close"

    const val PASSPHRASE_TITLE = "Key passphrase"
    const val PASSPHRASE_LABEL = "Passphrase (not saved)"
    const val PASSPHRASE_EXPLAIN =
        "This key file is protected with a passphrase. RIPley uses it once to open the file, then forgets it. " +
            "Opening can take a few seconds."
    const val PASSPHRASE_OPEN = "Import"

    fun notice(n: SshKeyNotice): String = when (n) {
        SshKeyNotice.Created -> "Key created. Share the public key with the boards that should accept it."
        SshKeyNotice.Imported -> "Key imported."
        SshKeyNotice.Deleted -> "Key deleted."
        SshKeyNotice.StoreFailed -> "Android could not store the key safely, so nothing was kept."
        SshKeyNotice.DeleteFailed -> "Could not delete the key. Try again, or clear the app's storage in Android settings."
        SshKeyNotice.AlreadyStored -> "RIPley already has a key. Delete it first."
        SshKeyNotice.Unreadable -> "Could not read that file."
        is SshKeyNotice.Refused -> problem(n.problem)
    }

    private fun problem(p: KeyFileProblem): String = "Not imported. " + when (p) {
        KeyFileProblem.TOO_LARGE -> "That file is too large to be a key."
        KeyFileProblem.NOT_A_KEY -> "That file is not an SSH private key."
        KeyFileProblem.PUBLIC_KEY -> "That is a public key. Pick the private key file, the one without .pub."
        KeyFileProblem.OLD_FORMAT -> "RIPley reads only OpenSSH's own key format. Convert the key on a computer, or create a key here."
        KeyFileProblem.NOT_ED25519 -> "Only Ed25519 keys are supported, and that is another type."
        KeyFileProblem.DAMAGED -> "The key file is damaged or incomplete."
        KeyFileProblem.UNSUPPORTED_ENCRYPTION -> "The file's passphrase protection is a kind RIPley does not support."
        KeyFileProblem.WRONG_PASSPHRASE -> "That passphrase does not open the key. Import the file again to retry."
    }
}
