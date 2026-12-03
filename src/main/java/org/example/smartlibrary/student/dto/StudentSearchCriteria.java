package org.example.smartlibrary.student.dto;

/**
 * Optional filters for GET /students.
 *
 * @param keyword         prefix of student code or part of the full name
 * @param classDepartment exact class/department
 * @param hasAccount      true = linked to a login account, false = not linked
 */
public record StudentSearchCriteria(String keyword, String classDepartment, Boolean hasAccount) {
}
