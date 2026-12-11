package com.polyconnect.service;

import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Generates clean, simple official portal HTML email bodies
 * with plain-text alternatives for SBTET Telangana / POLYCONNECT.
 */
@Service
public class EmailTemplateService {

    private static final String HEADER_COLOR = "#0B3D63";
    private static final String ACCENT_BLUE = "#35A5F1";

    public String renderOtpEmailHtml(String fullName, String identifier, String otp, int expiryMinutes) {
        String safeName = safe(fullName, "User");
        String safePin = safe(identifier, "-");
        String safeOtp = safe(otp, "");

        String body = """
            <p style="margin:0 0 12px;">Dear <strong>%s</strong>,</p>
            <p style="margin:0 0 14px;">
              Your One-Time Password (OTP) to reset your POLYCONNECT password for PIN <strong>%s</strong> is:
            </p>
            <div style="margin:14px 0;padding:12px 18px;background:#F8FAFC;border:1px solid #CBD5E1;display:inline-block;font-family:Consolas,'Courier New',monospace;font-size:24px;font-weight:700;letter-spacing:5px;color:#0B3D63;">
              %s
            </div>
            <p style="margin:14px 0 8px;">
              This OTP is valid for <strong>%d minutes</strong>. Never share this OTP with anyone.
            </p>
            <p style="margin:0 0 16px;color:#475569;font-size:13px;">
              If you did not request a password reset, please ignore this email.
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
            <p style="margin:0 0 12px;">Dear <strong>%s</strong>,</p>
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
            <p style="margin:0 0 12px;">Dear <strong>%s</strong>,</p>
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
            <div style="color:#1E293B;font-size:14px;line-height:1.65;white-space:pre-line;">%s</div>
            <div style="margin-top:16px;">%s</div>
            """.formatted(escapeHtml(safe(plainTextBody, "")), renderSimpleSignOff());
        return wrapGovLayout(safe(subject, "Portal Notification"), body);
    }

    private String wrapGovLayout(String title, String innerBodyHtml) {
        return """
            <!DOCTYPE html>
            <html lang="en">
            <head><meta charset="UTF-8"><meta name="viewport" content="width=device-width,initial-scale=1.0"></head>
            <body style="margin:0;padding:0;background-color:#F1F5F9;font-family:Arial,Helvetica,sans-serif;color:#1E293B;">
              <table role="presentation" width="100%%" cellspacing="0" cellpadding="0" border="0" style="background-color:#F1F5F9;padding:20px 12px;">
                <tr>
                  <td align="center">
                    <table role="presentation" width="580" cellspacing="0" cellpadding="0" border="0" style="max-width:580px;width:100%%;background-color:#FFFFFF;border:1px solid #CBD5E1;">
                      <tr>
                        <td style="background-color:%s;padding:14px 20px;border-bottom:3px solid %s;">
                          <div style="font-size:15px;font-weight:700;color:#FFFFFF;">
                            SBTET Telangana &mdash; POLYCONNECT
                          </div>
                          <div style="font-size:12px;margin-top:3px;color:#E2E8F0;">
                            %s
                          </div>
                        </td>
                      </tr>
                      <tr>
                        <td style="padding:20px;font-size:14px;line-height:1.6;color:#1E293B;">
                          %s
                        </td>
                      </tr>
                      <tr>
                        <td style="background-color:#F8FAFC;padding:12px 20px;border-top:1px solid #E2E8F0;color:#64748B;font-size:11px;line-height:1.5;">
                          This is an automated email from POLYCONNECT (SBTET Telangana). Please do not reply.
                        </td>
                      </tr>
                    </table>
                  </td>
                </tr>
              </table>
            </body>
            </html>
            """.formatted(HEADER_COLOR, ACCENT_BLUE, escapeHtml(title), innerBodyHtml);
    }

    private String renderSimpleSignOff() {
        return """
            <p style="margin:0;color:#334155;font-size:13px;line-height:1.5;">
              Regards,<br/>
              <strong>POLYCONNECT Portal</strong><br/>
              SBTET Telangana
            </p>
            """;
    }

    private String renderKeyValueTable(Map<String, String> details) {
        StringBuilder sb = new StringBuilder();
        sb.append("<table role=\"presentation\" width=\"100%\" cellspacing=\"0\" cellpadding=\"0\" border=\"0\" ")
          .append("style=\"border-collapse:collapse;margin:12px 0;border:1px solid #CBD5E1;\">");
        for (Map.Entry<String, String> entry : details.entrySet()) {
            sb.append("<tr>")
              .append("<td style=\"padding:8px 10px;background:#F8FAFC;border-bottom:1px solid #CBD5E1;border-right:1px solid #CBD5E1;font-size:12px;font-weight:700;color:#334155;width:34%;\">")
              .append(escapeHtml(entry.getKey()))
              .append("</td>")
              .append("<td style=\"padding:8px 10px;background:#FFFFFF;border-bottom:1px solid #CBD5E1;font-size:13px;color:#0F172A;\">")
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
