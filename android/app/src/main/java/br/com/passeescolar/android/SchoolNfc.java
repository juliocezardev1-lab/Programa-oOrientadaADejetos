package br.com.passeescolar.android;

import android.nfc.NdefMessage;
import android.nfc.NdefRecord;
import android.nfc.Tag;
import android.nfc.tech.Ndef;
import android.nfc.tech.NdefFormatable;
import br.com.passeescolar.core.PasseEngine;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

final class SchoolNfc {
    private SchoolNfc() { }

    static String read(Tag tag) throws Exception {
        Ndef ndef = Ndef.get(tag);
        if (ndef == null) throw new IOException("O cartão precisa estar formatado como NDEF.");
        ndef.connect();
        try {
            String token = readToken(ndef.getNdefMessage());
            if (token == null) throw new IOException("Cartão sem identificador de " + PasseEngine.APP_NAME + ".");
            return token;
        } finally { ndef.close(); }
    }

    static void write(Tag tag, String token) throws Exception {
        if (!valid(token)) throw new IOException("Identificador NFC inválido.");
        NdefMessage message = new NdefMessage(NdefRecord.createTextRecord("pt", token));
        Ndef ndef = Ndef.get(tag);
        if (ndef != null) {
            ndef.connect();
            try {
                NdefMessage previous = ndef.getNdefMessage();
                if (previous != null && !empty(previous) && readToken(previous) == null) throw new IOException("Use uma etiqueta vazia ou de " + PasseEngine.APP_NAME + ".");
                if (!ndef.isWritable()) throw new IOException("A etiqueta está protegida contra gravação.");
                if (ndef.getMaxSize() < message.toByteArray().length) throw new IOException("A etiqueta tem espaço insuficiente.");
                ndef.writeNdefMessage(message);
                if (!token.equals(readToken(ndef.getNdefMessage()))) throw new IOException("Não foi possível conferir a gravação. Aproxime novamente.");
            } finally { ndef.close(); }
            return;
        }
        NdefFormatable blank = NdefFormatable.get(tag);
        if (blank == null) throw new IOException("Etiqueta incompatível com gravação NDEF.");
        blank.connect();
        try { blank.format(message); } finally { blank.close(); }
    }

    private static boolean empty(NdefMessage message) {
        for (NdefRecord record : message.getRecords()) if (record.getTnf() != NdefRecord.TNF_EMPTY) return false;
        return true;
    }
    static String readToken(NdefMessage message) {
        if (message == null) return null;
        for (NdefRecord record : message.getRecords()) {
            if (record.getTnf() != NdefRecord.TNF_WELL_KNOWN || !Arrays.equals(record.getType(), NdefRecord.RTD_TEXT)) continue;
            byte[] bytes = record.getPayload();
            if (bytes.length == 0 || bytes.length > 350) continue;
            int offset = 1 + (bytes[0] & 0x3f);
            if (offset >= bytes.length) continue;
            String value = new String(bytes, offset, bytes.length - offset, (bytes[0] & 0x80) == 0 ? StandardCharsets.UTF_8 : StandardCharsets.UTF_16);
            if (valid(value)) return value;
        }
        return null;
    }
    private static boolean valid(String token) { return token.matches("passe:v1:[A-Za-z0-9_-]{43}"); }
}
