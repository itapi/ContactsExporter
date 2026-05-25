package com.iFilter.ContactsBackup;

import android.Manifest;
import android.app.Activity;
import android.content.ContentResolver;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.os.Bundle;
import android.os.Environment;
import android.provider.ContactsContract;
import android.util.Log;

import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Silent activity that exports all contacts to VCF format
 * Logs progress to logcat for monitoring by external app
 */
public class ContactExporterActivity extends Activity {

    private static final String TAG = "ContactExporter";
    private static final int PERMISSION_REQUEST_CODE = 1001;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        Log.i(TAG, "Activity started");

        // Check permissions
        if (hasRequiredPermissions()) {
            Log.i(TAG, "Permissions granted, starting export");
            exportContacts();
        } else {
            Log.i(TAG, "Requesting permissions");
            requestPermissions();
        }
    }

    /**
     * Check if we have all required permissions
     */
    private boolean hasRequiredPermissions() {
        return ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CONTACTS)
                == PackageManager.PERMISSION_GRANTED;
    }

    /**
     * Request necessary permissions
     */
    private void requestPermissions() {
        ActivityCompat.requestPermissions(
                this,
                new String[] {
                        Manifest.permission.READ_CONTACTS,
                        Manifest.permission.WRITE_EXTERNAL_STORAGE
                },
                PERMISSION_REQUEST_CODE
        );
    }

    /**
     * Handle permission request result
     */
    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);

        if (requestCode == PERMISSION_REQUEST_CODE) {
            boolean allGranted = true;
            for (int result : grantResults) {
                if (result != PackageManager.PERMISSION_GRANTED) {
                    allGranted = false;
                    break;
                }
            }

            if (allGranted) {
                Log.i(TAG, "Permissions granted after request");
                exportContacts();
            } else {
                Log.e(TAG, "EXPORT_FAILED: Permissions denied by user");
                finish();
            }
        }
    }

    /**
     * Main export function
     */
    private void exportContacts() {
        try {
            Log.i(TAG, "EXPORT_STARTED");

            // Get output directory - use app-specific external storage (no permission needed on API 29+)
            File outputDir = getExternalFilesDir(null);
            if (outputDir == null) {
                // Fallback to public directory (requires WRITE_EXTERNAL_STORAGE)
                outputDir = new File(Environment.getExternalStorageDirectory(), "ContactsBackup");
                outputDir.mkdirs();
            }

            File vcfFile = new File(outputDir, "contacts.vcf");
            Log.i(TAG, "Output file: " + vcfFile.getAbsolutePath());

            // Get all contacts
            List<ContactData> contacts = fetchAllContacts();
            Log.i(TAG, "Found " + contacts.size() + " contacts");

            if (contacts.isEmpty()) {
                Log.i(TAG, "EXPORT_COMPLETE: No contacts found");
                finish();
                return;
            }

            // Write VCF file
            writeVcfFile(vcfFile, contacts);

            // Verify file was created
            if (vcfFile.exists() && vcfFile.length() > 0) {
                Log.i(TAG, "EXPORT_COMPLETE: " + vcfFile.getAbsolutePath() + " (" + vcfFile.length() + " bytes)");
            } else {
                Log.e(TAG, "EXPORT_FAILED: File not created or empty");
            }

        } catch (Exception e) {
            Log.e(TAG, "EXPORT_FAILED: " + e.getMessage(), e);
        } finally {
            finish();
        }
    }

    /**
     * Fetch all contacts from device
     */
    private List<ContactData> fetchAllContacts() {
        List<ContactData> contacts = new ArrayList<>();
        ContentResolver resolver = getContentResolver();

        // Query for all contacts
        Cursor cursor = resolver.query(
                ContactsContract.Contacts.CONTENT_URI,
                null,
                null,
                null,
                ContactsContract.Contacts.DISPLAY_NAME + " ASC"
        );

        if (cursor == null) {
            Log.e(TAG, "Cursor is null");
            return contacts;
        }

        try {
            while (cursor.moveToNext()) {
                String id = cursor.getString(cursor.getColumnIndex(ContactsContract.Contacts._ID));
                String name = cursor.getString(cursor.getColumnIndex(ContactsContract.Contacts.DISPLAY_NAME));

                ContactData contact = new ContactData();
                contact.id = id;
                contact.displayName = name;

                // Get phone numbers
                contact.phoneNumbers = fetchPhoneNumbers(id);

                // Get email addresses
                contact.emails = fetchEmails(id);

                contacts.add(contact);
            }
        } finally {
            cursor.close();
        }

        return contacts;
    }

    /**
     * Fetch phone numbers for a contact
     */
    private List<String> fetchPhoneNumbers(String contactId) {
        List<String> numbers = new ArrayList<>();
        ContentResolver resolver = getContentResolver();

        Cursor phoneCursor = resolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                null,
                ContactsContract.CommonDataKinds.Phone.CONTACT_ID + " = ?",
                new String[]{contactId},
                null
        );

        if (phoneCursor != null) {
            try {
                while (phoneCursor.moveToNext()) {
                    String number = phoneCursor.getString(
                            phoneCursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                    );
                    if (number != null && !number.isEmpty()) {
                        numbers.add(number);
                    }
                }
            } finally {
                phoneCursor.close();
            }
        }

        return numbers;
    }

    /**
     * Fetch email addresses for a contact
     */
    private List<String> fetchEmails(String contactId) {
        List<String> emails = new ArrayList<>();
        ContentResolver resolver = getContentResolver();

        Cursor emailCursor = resolver.query(
                ContactsContract.CommonDataKinds.Email.CONTENT_URI,
                null,
                ContactsContract.CommonDataKinds.Email.CONTACT_ID + " = ?",
                new String[]{contactId},
                null
        );

        if (emailCursor != null) {
            try {
                while (emailCursor.moveToNext()) {
                    String email = emailCursor.getString(
                            emailCursor.getColumnIndex(ContactsContract.CommonDataKinds.Email.ADDRESS)
                    );
                    if (email != null && !email.isEmpty()) {
                        emails.add(email);
                    }
                }
            } finally {
                emailCursor.close();
            }
        }

        return emails;
    }

    /**
     * Write contacts to VCF file
     */
    private void writeVcfFile(File file, List<ContactData> contacts) throws IOException {
        FileOutputStream fos = new FileOutputStream(file);

        try {
            for (ContactData contact : contacts) {
                // Write VCF 3.0 format
                StringBuilder vcf = new StringBuilder();
                vcf.append("BEGIN:VCARD\n");
                vcf.append("VERSION:3.0\n");

                // Name
                if (contact.displayName != null) {
                    vcf.append("FN:").append(escapeVcf(contact.displayName)).append("\n");
                    vcf.append("N:").append(escapeVcf(contact.displayName)).append(";;;;\n");
                }

                // Phone numbers
                for (String phone : contact.phoneNumbers) {
                    vcf.append("TEL;TYPE=CELL:").append(escapeVcf(phone)).append("\n");
                }

                // Emails
                for (String email : contact.emails) {
                    vcf.append("EMAIL;TYPE=INTERNET:").append(escapeVcf(email)).append("\n");
                }

                vcf.append("END:VCARD\n\n");

                fos.write(vcf.toString().getBytes("UTF-8"));
            }
        } finally {
            fos.close();
        }
    }

    /**
     * Escape special characters in VCF format
     */
    private String escapeVcf(String value) {
        if (value == null) return "";
        return value.replace("\\", "\\\\")
                .replace(",", "\\,")
                .replace(";", "\\;")
                .replace("\n", "\\n");
    }

    /**
     * Simple data class for contact info
     */
    private static class ContactData {
        String id;
        String displayName;
        List<String> phoneNumbers = new ArrayList<>();
        List<String> emails = new ArrayList<>();
    }
}
