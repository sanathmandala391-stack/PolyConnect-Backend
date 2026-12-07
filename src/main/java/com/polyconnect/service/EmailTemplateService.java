package com.polyconnect.service;

import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Generates responsive, government-portal styled (SBTET Telangana #35A5F1 blue & crisp white)
 * HTML email bodies along with clean plain-text alternatives.
 */
@Service
public class EmailTemplateService {

    private static final String HEADER_COLOR = "#35A5F1";
    private static final String DARK_BLUE = "#005A9C";

    public String renderOtpEmailHtml(String fullName, String identifier, String otp, int expiryMinutes) {
        Map<String, String> details = new LinkedHashMap<>();
        details.put("Student / User", safe(fullName, "PolyConnect User"));
        details.put("PIN / Username", safe(identifier, "-"));
        details.put("Validity", expiryMinutes + " minutes");

        String body = """
            <p style="margin:0 0 14px;color:#1e293b;font-size:14px;line-height:1.6;">
              Dear <strong>%s</strong>,
            </p>
            <p style="margin:0 0 16px;color:#334155;font-size:14px;line-height:1.6;">
              Use the One-Time Password (OTP) below to verify your identity and reset your POLYCONNECT portal password.
            </p>
            <div style="margin:18px 0;padding:18px;border:2px dashed #35A5F1;background:#f0f9ff;text-align:center;">
              <div style="font-size:11px;letter-spacing:1.2px;text-transform:uppercase;color:#0369a1;font-weight:700;margin-bottom:6px;">
                One-Time Password
              </div>
              <div style="font-size:28px;font-weight:800;letter-spacing:6px;color:#0c4a6e;font-family:Consolas,monospace;">
                %s
              </div>
              <div style="font-size:12px;color:#475569;margin-top:6px;">
                Expires in %d minutes
              </div>
            </div>
            %s
            <div style="margin-top:16px;padding:12px 14px;border-left:4px solid #dc2626;background:#fef2f2;color:#7f1d1d;font-size:12px;line-height:1.5;">
              <strong>Security Notice:</strong> Never share this OTP with anyone. POLYCONNECT or SBTET staff will never ask you for your OTP or password. If you did not request this reset, you can safely ignore this message.
            </div>
            """.formatted(
            escapeHtml(safe(fullName, "PolyConnect User")),
            escapeHtml(safe(otp, "")),
            expiryMinutes,
            renderKeyValueTable(details)
        );

        return wrapGovLayout("Password Reset Verification OTP", "OFFICIAL ACCOUNT SECURITY NOTIFICATION", body);
    }

    public String renderRevocationEmailHtml(
        String fullName,
        String identifier,
        String category,
        String duration,
        String reason
    ) {
        Map<String, String> details = new LinkedHashMap<>();
        details.put("Account Holder", safe(fullName, "User"));
        details.put("PIN / ID", safe(identifier, "-"));
        details.put("Notice Category", safe(category, "Disciplinary / Security Review"));
        details.put("Suspension Duration", safe(duration, "Until Reviewed"));
        details.put("Reason", safe(reason, "Policy compliance review"));

        String body = """
            <p style="margin:0 0 14px;color:#1e293b;font-size:14px;line-height:1.6;">
              Dear <strong>%s</strong>,
            </p>
            <p style="margin:0 0 16px;color:#334155;font-size:14px;line-height:1.6;">
              This is an official notification from the <strong>POLYCONNECT Administration</strong>. Access to your portal account has been temporarily <strong>REVOKED / SUSPENDED</strong>.
            </p>
            %s
            <p style="margin:16px 0 0;color:#475569;font-size:13px;line-height:1.6;">
              Please contact your Head of Department (HOD) or Polytechnic Administration if you believe this action requires review.
            </p>
            """.formatted(
            escapeHtml(safe(fullName, "User")),
            renderKeyValueTable(details)
        );

        return wrapGovLayout("Account Access Suspended", "DISCIPLINARY / ADMINISTRATIVE NOTICE", body);
    }

    public String renderRestorationEmailHtml(String fullName, String identifier, String reason) {
        Map<String, String> details = new LinkedHashMap<>();
        details.put("Account Holder", safe(fullName, "User"));
        details.put("PIN / ID", safe(identifier, "-"));
        details.put("Status", "ACTIVE / RESTORED");
        details.put("Remarks", safe(reason, "Access cleared by Administrator"));

        String body = """
            <p style="margin:0 0 14px;color:#1e293b;font-size:14px;line-height:1.6;">
              Dear <strong>%s</strong>,
            </p>
            <p style="margin:0 0 16px;color:#334155;font-size:14px;line-height:1.6;">
              Your access to the <strong>POLYCONNECT Student & Academic Portal</strong> has been officially <strong>RESTORED</strong>.
            </p>
            %s
            <p style="margin:16px 0 0;color:#475569;font-size:13px;line-height:1.6;">
              You may now sign in normally using your credentials.
            </p>
            """.formatted(
            escapeHtml(safe(fullName, "User")),
            renderKeyValueTable(details)
        );

        return wrapGovLayout("Account Access Restored", "ADMINISTRATIVE CONFIRMATION", body);
    }

    public String renderGeneralNotificationHtml(String subject, String plainTextBody) {
        String body = """
            <div style="color:#1e293b;font-size:14px;line-height:1.7;white-space:pre-line;">%s</div>
            """.formatted(escapeHtml(safe(plainTextBody, "")));
        return wrapGovLayout(safe(subject, "PolyConnect Notification"), "TELANGANA SBTET ACADEMIC PORTAL", body);
    }

    private String wrapGovLayout(String title, String eyebrow, String innerBodyHtml) {
        return """
            <!DOCTYPE html>
            <html lang="en">
            <head><meta charset="UTF-8"><meta name="viewport" content="width=device-width,initial-scale=1.0"></head>
            <body style="margin:0;padding:0;background-color:#f1f5f9;font-family:Arial,Helvetica,sans-serif;">
              <table role="presentation" width="100%%" cellspacing="0" cellpadding="0" border="0" style="background-color:#f1f5f9;padding:24px 12px;">
                <tr>
                  <td align="center">
                    <table role="presentation" width="600" cellspacing="0" cellpadding="0" border="0" style="max-width:600px;width:100%%;background-color:#ffffff;border:1px solid #cbd5e1;">
                      <tr>
                        <td style="background-color:%s;padding:20px 24px;color:#ffffff;border-bottom:4px solid %s;">
                          <div style="font-size:11px;letter-spacing:1.2px;text-transform:uppercase;font-weight:700;opacity:0.95;">%s</div>
                          <div style="font-size:20px;font-weight:700;margin-top:4px;">%s</div>
                          <div style="font-size:12px;margin-top:4px;opacity:0.92;">POLYCONNECT &bull; Telangana SBTET Polytechnic Portal</div>
                        </td>
                      </tr>
                      <tr>
                        <td style="padding:24px;">
                          %s
                        </td>
                      </tr>
                      <tr>
                        <td style="background-color:#f8fafc;padding:14px 24px;border-top:1px solid #e2e8f0;color:#64748b;font-size:11px;line-height:1.5;">
                          This is an automated service message from <strong>POLYCONNECT</strong>. Please do not reply directly unless specified.
                        </td>
                      </tr>
                    </table>
                  </td>
                </tr>
              </table>
            </body>
            </html>
            """.formatted(HEADER_COLOR, DARK_BLUE, escapeHtml(eyebrow), escapeHtml(title), innerBodyHtml);
    }

    private String renderKeyValueTable(Map<String, String> details) {
        StringBuilder sb = new StringBuilder();
        sb.append("<table role=\"presentation\" width=\"100%\" cellspacing=\"0\" cellpadding=\"0\" border=\"0\" ")
          .append("style=\"border-collapse:collapse;margin:14px 0;border:1px solid #e2e8f0;\">");
        for (Map.Entry<String, String> entry : details.entrySet()) {
            sb.append("<tr>")
              .append("<td style=\"padding:8px 12px;background:#f8fafc;border-bottom:1px solid #e2e8f0;font-size:12px;font-weight:700;color:#475569;width:36%;\">")
              .append(escapeHtml(entry.getKey()))
              .append("</td>")
              .append("<td style=\"padding:8px 12px;background:#ffffff;border-bottom:1px solid #e2e8f0;font-size:13px;color:#0f172a;\">")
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
