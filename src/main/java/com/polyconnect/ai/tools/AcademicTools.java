package com.polyconnect.ai.tools;

import org.springframework.stereotype.Component;

import java.util.Map;

@Component
public class AcademicTools {

    /**
     * Provides curriculum guidance and syllabus references for SBTET diploma subjects.
     */
    public Map<String, Object> getDiplomaCurriculumGuidance(String subjectCode, String topic) {
        return Map.of(
            "curriculum", "Telangana State Board of Technical Education and Training (SBTET)",
            "scheme", "C21 / C24 Diploma Engineering Syllabus",
            "subject", subjectCode != null ? subjectCode.toUpperCase() : "DIPLOMA",
            "topic", topic != null ? topic : "General",
            "boardExamGuidance", "In SBTET board examinations, prioritize: (1) Standard definitions, (2) Labeled neat circuit diagrams / flowcharts, (3) Step-by-step mathematical derivations with SI units, and (4) Proper syntax code blocks."
        );
    }
}
