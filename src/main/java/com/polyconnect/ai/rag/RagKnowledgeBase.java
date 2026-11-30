package com.polyconnect.ai.rag;

import java.util.List;

public class RagKnowledgeBase {

    public record KnowledgeDocument(String id, String title, String category, String scheme, String content) {}

    public static final List<KnowledgeDocument> SBTET_REGULATIONS = List.of(
        new KnowledgeDocument(
            "REG-ATT-01",
            "Attendance Requirement and Eligibility for Semester End Exams",
            "Attendance",
            "C21/C24",
            """
            SBTET Academic Regulations Section 4.1:
            1. A candidate shall be permitted to appear for the Semester End Examination (SEE) in theory/practical subjects if he/she has put in a minimum of 75% attendance in aggregate in that semester.
            2. The candidate who has attendance between 65% and less than 75% on genuine medical grounds may be permitted for examination on payment of the prescribed Condonation Fee, subject to production of a valid medical certificate from a Registered Medical Practitioner not below the rank of Civil Assistant Surgeon.
            3. Candidates whose attendance is less than 65% in aggregate shall NOT be eligible to appear for the examinations under any circumstances, and they will be DETAINED in that semester. They must seek readmission in the same semester during subsequent academic years.
            """
        ),
        new KnowledgeDocument(
            "REG-PRO-02",
            "Promotion Rules from Year to Year and Semester to Semester",
            "Promotion",
            "C21/C24",
            """
            SBTET Academic Regulations Section 8 - Rules of Promotion:
            1. Promotion from 1st Year (Sem 1 & 2) to 2nd Year (Sem 3):
               A student is promoted from 1st semester to 2nd semester irrespective of number of backlogs, provided they have satisfied minimum attendance requirements (>=75% or >=65% with condonation).
            2. Promotion from 2nd Year (Sem 3 & 4) to 3rd Year (Sem 5):
               A student shall be eligible for promotion to 5th semester (Final Year) only if they pass at least 50% of the total subjects of 1st and 2nd semesters combined.
            3. A candidate who does not satisfy the promotion criteria shall be detained on academic grounds (credit/backlog detention) until they clear the required percentage of subjects.
            """
        ),
        new KnowledgeDocument(
            "REG-EXM-03",
            "Minimum Passing Marks in Theory and Practical Examinations",
            "Examination",
            "C21/C24",
            """
            SBTET Academic Regulations Section 6 - Evaluation and Pass Standards:
            1. Theory Subjects:
               - Continuous Internal Assessment (CIE): Maximum 20 or 40 marks depending on scheme.
               - Semester End Examination (SEE): Maximum 80 or 60 marks.
               - A candidate must secure a minimum of 35% marks in the Semester End Examination (SEE) alone, and 35% in aggregate (CIE + SEE) to be declared passed in that subject.
            2. Practical / Laboratory Subjects:
               - A candidate must secure a minimum of 50% marks in the Semester End Practical Examination, and 50% in aggregate (CIE + SEE) to pass in practical subjects.
            3. Classification of Diploma:
               - First Class with Distinction: CGPA >= 7.50 (in first attempt without any backlogs).
               - First Class: CGPA >= 6.50 and < 7.50.
               - Second Class: CGPA >= 5.00 and < 6.50.
               - Pass Class: CGPA >= 3.50 and < 5.00.
            """
        ),
        new KnowledgeDocument(
            "REG-REV-04",
            "Recounting, Re-verification, and Photo Copy of Answer Scripts",
            "Revaluation",
            "C21/C24",
            """
            SBTET Academic Regulations Section 11 - Revaluation and Recounting:
            1. Candidates who desire recounting of marks can apply online within 7 days of results publication by paying the prescribed fee (approx Rs. 400 per subject).
            2. Candidates seeking Re-verification / Revaluation with Photo Copy of valued answer script can apply online within 10 days of results declaration by paying the prescribed fee (approx Rs. 1000 per subject).
            3. If the marks secured in revaluation are higher than the original marks by 5% or more, the higher marks will be awarded and a revised marks memo will be issued.
            """
        ),
        new KnowledgeDocument(
            "REG-IND-05",
            "Industrial Training Guidelines and Evaluation",
            "Industrial Training",
            "C21/C24",
            """
            SBTET Academic Regulations Section 9 - Industrial Training:
            1. Every diploma engineering student must undergo 6 months of mandatory Industrial Training in either the 5th or 6th semester as per curriculum design.
            2. Students are placed in authorized government departments, public sector undertakings, or private industries recognized by SBTET.
            3. Evaluation consists of:
               - Continuous Industrial Assessment by Industry Mentor: 200 marks.
               - Maintenance of Daily Training Diary and Logbook: 100 marks.
               - Final Seminar, Project Presentation, and Viva Voce conducted by Institutional and External Examiners: 200 marks.
            4. Minimum 50% marks are required to pass the Industrial Training semester.
            """
        ),
        new KnowledgeDocument(
            "REG-CET-06",
            "TG-ECET Eligibility and Lateral Entry into B.Tech",
            "Higher Education",
            "All Schemes",
            """
            Telangana State Engineering Common Entrance Test (TG-ECET) Guidelines:
            1. Eligibility: Candidates must hold a 3-year Diploma in Engineering and Technology from SBTET Telangana or recognized state board with a minimum of 45% marks (40% for reserved categories).
            2. Lateral Entry: Qualifiers are admitted directly into the 2nd year (3rd semester) of 4-year B.Tech / B.E. degree courses in government and private engineering colleges in Telangana.
            3. Exam Pattern: Total 200 marks (Mathematics: 50 marks, Physics: 25 marks, Chemistry: 25 marks, and Engineering Branch Core Subjects: 100 marks). Duration: 3 hours.
            """
        ),
        new KnowledgeDocument(
            "REG-MAL-07",
            "Malpractice Rules and Penalties in Board Examinations",
            "Discipline",
            "All Schemes",
            """
            SBTET Examination Bylaws - Malpractice Scale:
            1. Possession of unauthorized materials, chits, cell phones, smart watches, or programmable calculators in the examination hall: Expulsion from the examination and cancellation of performance in that subject.
            2. Copying from another candidate or helping another candidate: Cancellation of performance in all subjects of that examination session.
            3. Impersonation: Rustication from the polytechnic institution for 3 academic years, cancellation of all prior exam registrations, and police action under the AP/Telangana Public Examinations Act.
            """
        )
    );
}
