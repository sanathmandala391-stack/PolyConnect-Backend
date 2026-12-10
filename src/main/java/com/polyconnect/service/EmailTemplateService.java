package com.polyconnect.service;

import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Generates official Telangana Government / SBTET memorandum-styled
 * HTML email bodies along with clean plain-text alternatives.
 */
@Service
public class EmailTemplateService {

    private static final String HEADER_COLOR = "#0B3D63";
    private static final String ACCENT_BLUE = "#35A5F1";
    private static final String GOLD_RULE = "#C59B27";

    public String renderOtpEmailHtml(String fullName, String identifier, String otp, int expiryMinutes) {
        String safeName = safe(fullName, "PolyConnect User");
        String safePin = safe(identifier, "-");
        String safeOtp = safe(otp, "");

        Map<String, String> details = new LinkedHashMap<>();
        details.put("Candidate / User Name", safeName);
        details.put("PIN / User ID", safePin);
        details.put("One-Time Password (OTP)", "__OTP_PLACEHOLDER__");
        details.put("Validity Period", expiryMinutes + " Minutes from Time of Issue");

        String tableHtml = renderKeyValueTable(details).replace(
            escapeHtml("__OTP_PLACEHOLDER__"),
            "<span style=\"display:inline-block;padding:4px 10px;background-color:#EEF4FA;border:1px solid #0B3D63;"
                + "font-family:Consolas,'Courier New',monospace;font-size:21px;font-weight:700;letter-spacing:5px;"
                + "color:#0B3D63;\">" + escapeHtml(safeOtp) + "</span>"
        );

        String body = """
            <p style="margin:0 0 12px;color:#0F172A;font-size:14px;line-height:1.6;">
              Sir / Madam (<strong>%s</strong>),
            </p>
            <p style="margin:0 0 16px;color:#1E293B;font-size:14px;line-height:1.65;">
              With reference to your password reset request submitted on the <strong>POLYCONNECT &mdash; Telangana SBTET Polytechnic Portal</strong>, your official One-Time Verification Password (OTP) details are furnished below:
            </p>
            %s
            <div style="margin-top:16px;padding:12px 14px;border:1px solid #CBD5E1;border-left:4px solid #0B3D63;background:#F8FAFC;color:#1E293B;font-size:12px;line-height:1.6;">
              <strong>STATUTORY SECURITY ADVISORY:</strong> Never share this OTP with anyone. This One-Time Password is confidential and valid strictly for %d minutes. Officials of SBTET Telangana or POLYCONNECT Administration never solicit OTPs or passwords by telephone, SMS, or email. If this request was not initiated by you, kindly disregard this communication.
            </div>
            %s
            """.formatted(
            escapeHtml(safeName),
            tableHtml,
            expiryMinutes,
            renderOfficialSignOff()
        );

        return wrapGovLayout(
            "Sub: Password Reset Verification One-Time Password (OTP)",
            "OFFICIAL ACCOUNT SECURITY MEMORANDUM",
            body
        );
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
        details.put("PIN / User ID", safe(identifier, "-"));
        details.put("Notice Category", safe(category, "Disciplinary / Security Review"));
        details.put("Suspension Duration", safe(duration, "Until Reviewed"));
        details.put("Recorded Remarks", safe(reason, "Policy compliance review"));

        String body = """
            <p style="margin:0 0 12px;color:#0F172A;font-size:14px;line-height:1.6;">
              Sir / Madam (<strong>%s</strong>),
            </p>
            <p style="margin:0 0 16px;color:#1E293B;font-size:14px;line-height:1.65;">
              This is an official communication from the <strong>POLYCONNECT Administration</strong>. Access to your portal account has been temporarily <strong>REVOKED / SUSPENDED</strong> as detailed below:
            </p>
            %s
            <p style="margin:14px 0 0;color:#334155;font-size:13px;line-height:1.6;">
              You are advised to contact your Head of Department (HOD) or Polytechnic Institution Administration for further clarification or review.
            </p>
            %s
            """.formatted(
            escapeHtml(safe(fullName, "User")),
            renderKeyValueTable(details),
            renderOfficialSignOff()
        );

        return wrapGovLayout(
            "Sub: Official Notice of Account Access Suspension",
            "ADMINISTRATIVE & DISCIPLINARY MEMORANDUM",
            body
        );
    }

    public String renderRestorationEmailHtml(String fullName, String identifier, String reason) {
        Map<String, String> details = new LinkedHashMap<>();
        details.put("Account Holder", safe(fullName, "User"));
        details.put("PIN / User ID", safe(identifier, "-"));
        details.put("Current Status", "ACTIVE / RESTORED");
        details.put("Administrative Remarks", safe(reason, "Access cleared by Administrator"));

        String body = """
            <p style="margin:0 0 12px;color:#0F172A;font-size:14px;line-height:1.6;">
              Sir / Madam (<strong>%s</strong>),
            </p>
            <p style="margin:0 0 16px;color:#1E293B;font-size:14px;line-height:1.65;">
              Your access to the <strong>POLYCONNECT &mdash; Telangana SBTET Polytechnic Portal</strong> has been officially <strong>RESTORED</strong>. Details are furnished below:
            </p>
            %s
            <p style="margin:14px 0 0;color:#334155;font-size:13px;line-height:1.6;">
              You may now sign in normally to the portal using your authorized credentials.
            </p>
            %s
            """.formatted(
            escapeHtml(safe(fullName, "User")),
            renderKeyValueTable(details),
            renderOfficialSignOff()
        );

        return wrapGovLayout(
            "Sub: Official Confirmation of Account Access Restoration",
            "ADMINISTRATIVE CONFIRMATION MEMORANDUM",
            body
        );
    }

    public String renderGeneralNotificationHtml(String subject, String plainTextBody) {
        String body = """
            <div style="color:#1E293B;font-size:14px;line-height:1.7;white-space:pre-line;">%s</div>
            %s
            """.formatted(escapeHtml(safe(plainTextBody, "")), renderOfficialSignOff());
        return wrapGovLayout(
            "Sub: " + safe(subject, "Official Academic Notification"),
            "OFFICIAL ACADEMIC & EXAMINATION COMMUNICATION",
            body
        );
    }

    private String wrapGovLayout(String title, String eyebrow, String innerBodyHtml) {
        return """
            <!DOCTYPE html>
            <html lang="en">
            <head><meta charset="UTF-8"><meta name="viewport" content="width=device-width,initial-scale=1.0"></head>
            <body style="margin:0;padding:0;background-color:#EEF2F6;font-family:Arial,Helvetica,sans-serif;">
              <table role="presentation" width="100%%" cellspacing="0" cellpadding="0" border="0" style="background-color:#EEF2F6;padding:24px 12px;">
                <tr>
                  <td align="center">
                    <table role="presentation" width="640" cellspacing="0" cellpadding="0" border="0" style="max-width:640px;width:100%%;background-color:#FFFFFF;border:1px solid #94A3B8;">
                      <tr>
                        <td style="height:4px;background-color:%s;font-size:0;line-height:0;">&nbsp;</td>
                      </tr>
                      <tr>
                        <td style="background-color:%s;padding:18px 24px;color:#FFFFFF;border-bottom:3px solid %s;">
                          <div style="font-size:10px;letter-spacing:1.4px;text-transform:uppercase;font-weight:700;color:#DBEAFE;">
                            Government of Telangana &bull; Department of Technical Education
                          </div>
                          <div style="font-size:17px;font-weight:700;margin-top:4px;letter-spacing:0.3px;font-family:Georgia,'Times New Roman',Times,serif;color:#FFFFFF;">
                            STATE BOARD OF TECHNICAL EDUCATION AND TRAINING (SBTET), TELANGANA
                          </div>
                          <div style="font-size:11px;margin-top:4px;color:#E2E8F0;letter-spacing:0.6px;text-transform:uppercase;">
                            POLYCONNECT &bull; Official Digital Academic &amp; Student Services Portal
                          </div>
                        </td>
                      </tr>
                      <tr>
                        <td style="background-color:#F8FAFC;padding:12px 24px;border-bottom:1px solid #CBD5E1;">
                          <table role="presentation" width="100%%" cellspacing="0" cellpadding="0" border="0">
                            <tr>
                              <td style="font-size:10px;letter-spacing:1.1px;text-transform:uppercase;font-weight:700;color:#0B3D63;">
                                %s
                              </td>
                              <td align="right" style="font-size:11px;font-weight:700;color:#475569;">
                                Portal Ref: SBTET-POLYCONNECT
                              </td>
                            </tr>
                          </table>
                          <div style="font-size:15px;font-weight:700;color:#0F172A;margin-top:5px;">
                            %s
                          </div>
                        </td>
                      </tr>
                      <tr>
                        <td style="padding:22px 24px;">
                          %s
                        </td>
                      </tr>
                      <tr>
                        <td style="background-color:#F1F5F9;padding:12px 24px;border-top:1px solid #CBD5E1;color:#475569;font-size:11px;line-height:1.5;">
                          <strong>Notice:</strong> This is a system-generated official communication issued via <strong>POLYCONNECT (TG SBTET Ecosystem)</strong>. Please do not reply directly to this automated address.
                        </td>
                      </tr>
                    </table>
                  </td>
                </tr>
              </table>
            </body>
            </html>
            """.formatted(ACCENT_BLUE, HEADER_COLOR, GOLD_RULE, escapeHtml(eyebrow), escapeHtml(title), innerBodyHtml);
    }

    private String renderOfficialSignOff() {
        return """
            <div style="margin-top:20px;padding-top:14px;border-top:1px solid #CBD5E1;font-size:13px;color:#0F172A;line-height:1.6;">
              Yours faithfully,<br/>
              <strong>Portal Administration</strong><br/>
              <span style="font-size:12px;color:#475569;">POLYCONNECT &bull; Telangana State Board of Technical Education &amp; Training (SBTET)</span>
            </div>
            """;
    }

    private String renderKeyValueTable(Map<String, String> details) {
        StringBuilder sb = new StringBuilder();
        sb.append("<table role=\"presentation\" width=\"100%\" cellspacing=\"0\" cellpadding=\"0\" border=\"0\" ")
          .append("style=\"border-collapse:collapse;margin:14px 0;border:1px solid #94A3B8;\">");
        for (Map.Entry<String, String> entry : details.entrySet()) {
            sb.append("<tr>")
              .append("<td style=\"padding:9px 12px;background:#EEF2F6;border-bottom:1px solid #CBD5E1;border-right:1px solid #CBD5E1;font-size:12px;font-weight:700;color:#334155;width:36%;\">")
              .append(escapeHtml(entry.getKey()))
              .append("</td>")
              .append("<td style=\"padding:9px 12px;background:#FFFFFF;border-bottom:1px solid #CBD5E1;font-size:13px;color:#0F172A;font-weight:600;\">")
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
