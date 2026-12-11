package com.polyconnect.service;

import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Generates clean, minimal email HTML bodies with plain-text alternatives
 * for SBTET Telangana / POLYCONNECT.
 */
@Service
public class EmailTemplateService {

    private static final String ACCENT_BLUE = "#35A5F1";
    private static final String TEXT_DARK = "#0F172A";

    public String renderOtpEmailHtml(String fullName, String identifier, String otp, int expiryMinutes) {
        String safeName = safe(fullName, "User");
        String safePin = safe(identifier, "-");
        String safeOtp = safe(otp, "");

        String body = """
            <p style="margin:0 0 12px;">Hi <strong>%s</strong>,</p>
            <p style="margin:0 0 14px;">
              Your password reset code for PIN <strong>%s</strong> is:
            </p>
            <div style="margin:12px 0 14px;">
              <span style="display:inline-block;padding:10px 18px;background:#F8FAFC;border:1px solid #CBD5E1;border-radius:4px;font-family:Consolas,'Courier New',monospace;font-size:22px;font-weight:700;letter-spacing:2px;color:#0F172A;user-select:all;-webkit-user-select:all;">%s</span>
              <div style="margin-top:5px;font-size:11px;color:#64748B;">Click or tap the code above to select and copy.</div>
            </div>
            <p style="margin:0 0 8px;">
              Valid for <strong>%d minutes</strong>. Never share this OTP with anyone.
            </p>
            <p style="margin:0 0 16px;color:#475569;font-size:13px;">
              If you did not request this, you can safely ignore this email.
            </p>
            %s
            """.formatted(
            escapeHtml(safeName),
            escapeHtml(safePin),
            escapeHtml(safeOtp),
            expiryMinutes,
            renderSimpleSignOff()
        );

        return wrapGovLayout("Password Reset OTP", body);
    }

    public String renderRevocationEmailHtml(
        String fullName,
        String identifier,
        String category,
        String duration,
        String reason
    ) {
        Map<String, String> details = new LinkedHashMap<>();
        details.put("Name", safe(fullName, "User"));
        details.put("PIN / ID", safe(identifier, "-"));
        details.put("Category", safe(category, "Account Review"));
        details.put("Duration", safe(duration, "Until Reviewed"));
        details.put("Reason", safe(reason, "Policy review"));

        String body = """
            <p style="margin:0 0 12px;">Hi <strong>%s</strong>,</p>
            <p style="margin:0 0 12px;">
              Your POLYCONNECT portal account access has been temporarily suspended.
            </p>
            %s
            <p style="margin:12px 0 16px;color:#475569;font-size:13px;">
              Please contact your Head of Department (HOD) or college administration for assistance.
            </p>
            %s
            """.formatted(
            escapeHtml(safe(fullName, "User")),
            renderKeyValueTable(details),
            renderSimpleSignOff()
        );

        return wrapGovLayout("Account Access Suspended", body);
    }

    public String renderRestorationEmailHtml(String fullName, String identifier, String reason) {
        Map<String, String> details = new LinkedHashMap<>();
        details.put("Name", safe(fullName, "User"));
        details.put("PIN / ID", safe(identifier, "-"));
        details.put("Status", "Active / Restored");
        details.put("Remarks", safe(reason, "Cleared by Administrator"));

        String body = """
            <p style="margin:0 0 12px;">Hi <strong>%s</strong>,</p>
            <p style="margin:0 0 12px;">
              Your POLYCONNECT portal account access has been restored. You can sign in normally now.
            </p>
            %s
            %s
            """.formatted(
            escapeHtml(safe(fullName, "User")),
            renderKeyValueTable(details),
            renderSimpleSignOff()
        );

        return wrapGovLayout("Account Access Restored", body);
    }

    public String renderGeneralNotificationHtml(String subject, String plainTextBody) {
        String body = """
            <div style="color:#1E293B;font-size:14px;line-height:1.6;white-space:pre-line;">%s</div>
            <div style="margin-top:16px;">%s</div>
            """.formatted(escapeHtml(safe(plainTextBody, "")), renderSimpleSignOff());
        return wrapGovLayout(safe(subject, "Portal Notification"), body);
    }

    private String wrapGovLayout(String title, String innerBodyHtml) {
        return """
            <!DOCTYPE html>
            <html lang="en">
            <head><meta charset="UTF-8"><meta name="viewport" content="width=device-width,initial-scale=1.0"></head>
            <body style="margin:0;padding:0;background-color:#FFFFFF;font-family:Arial,Helvetica,sans-serif;color:%s;">
              <table role="presentation" width="100%%" cellspacing="0" cellpadding="0" border="0" style="background-color:#FFFFFF;padding:12px;">
                <tr>
                  <td align="left">
                    <table role="presentation" width="560" cellspacing="0" cellpadding="0" border="0" style="max-width:560px;width:100%%;background-color:#FFFFFF;border-top:3px solid %s;">
                      <tr>
                        <td style="padding:14px 4px 10px;border-bottom:1px solid #E2E8F0;">
                          <div style="font-size:13px;font-weight:700;color:#0F172A;">
                            POLYCONNECT &bull; SBTET Telangana
                          </div>
                          <div style="font-size:12px;color:#475569;margin-top:2px;">
                            %s
                          </div>
                        </td>
                      </tr>
                      <tr>
                        <td style="padding:16px 4px;font-size:14px;line-height:1.6;color:#1E293B;">
                          %s
                        </td>
                      </tr>
                      <tr>
                        <td style="padding:10px 4px 0;border-top:1px solid #E2E8F0;color:#64748B;font-size:11px;line-height:1.5;">
                          Automated message from POLYCONNECT (SBTET Telangana). Do not reply.
                        </td>
                      </tr>
                    </table>
                  </td>
                </tr>
              </table>
            </body>
            </html>
            """.formatted(TEXT_DARK, ACCENT_BLUE, escapeHtml(title), innerBodyHtml);
    }

    private String renderSimpleSignOff() {
        return """
            <p style="margin:0;color:#475569;font-size:13px;line-height:1.5;">
              Regards,<br/>
              <strong>POLYCONNECT Portal</strong> (SBTET Telangana)
            </p>
            """;
    }

    private String renderKeyValueTable(Map<String, String> details) {
        StringBuilder sb = new StringBuilder();
        sb.append("<table role=\"presentation\" width=\"100%\" cellspacing=\"0\" cellpadding=\"0\" border=\"0\" ")
          .append("style=\"border-collapse:collapse;margin:12px 0;border:1px solid #CBD5E1;\">");
        for (Map.Entry<String, String> entry : details.entrySet()) {
            sb.append("<tr>")
              .append("<td style=\"padding:7px 10px;background:#F8FAFC;border-bottom:1px solid #CBD5E1;border-right:1px solid #CBD5E1;font-size:12px;font-weight:700;color:#334155;width:34%;\">")
              .append(escapeHtml(entry.getKey()))
              .append("</td>")
              .append("<td style=\"padding:7px 10px;background:#FFFFFF;border-bottom:1px solid #CBD5E1;font-size:13px;color:#0F172A;\">")
              .append(escapeHtml(entry.getValue()))
              .append("</td>")
              .append("</tr>");
        }
        sb.append("</table>");
        return sb.toString();
    }

    public static String escapeHtml(String input) {
        if (input == null) return "";
        return input
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&#39;");
    }

    private static String safe(String value, String fallback) {
        return (value == null || value.isBlank()) ? fallback : value;
    }
}
