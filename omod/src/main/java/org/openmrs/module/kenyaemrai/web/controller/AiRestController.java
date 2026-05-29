package org.openmrs.module.kenyaemrai.web.controller;

import org.codehaus.jackson.type.TypeReference;
import org.codehaus.jackson.map.ObjectMapper;
import org.openmrs.module.webservices.rest.web.RestConstants;
import org.openmrs.module.webservices.rest.web.v1_0.controller.BaseRestController;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.ResponseBody;

import java.io.InputStream;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Controller
@RequestMapping(value = "/rest/" + RestConstants.VERSION_1 + "/kenyaemr-ai")
public class AiRestController extends BaseRestController {
	
	private final ObjectMapper objectMapper = new ObjectMapper();
	
	private List<Map<String, Object>> workflows;
	
	private List<Map<String, Object>> programEnrollments;
	
	@RequestMapping(method = RequestMethod.GET, value = "/api/ai/health")
	@ResponseBody
	public Map<String, Object> health() {
		Map<String, Object> knowledge = new LinkedHashMap<String, Object>();
		knowledge.put("workflows", getWorkflows().size());
		knowledge.put("programEnrollments", getProgramEnrollments().size());
		
		Map<String, Object> response = new LinkedHashMap<String, Object>();
		response.put("ok", true);
		response.put("service", "kenyaemr-ai-omod");
		response.put("knowledge", knowledge);
		return response;
	}
	
	@RequestMapping(method = RequestMethod.POST, value = "/api/ai/chat")
	@ResponseBody
	public Map<String, Object> chat(@RequestBody Map<String, Object> payload) {
		String conversationId = stringValue(payload.get("conversationId"));
		if (conversationId.length() == 0) {
			conversationId = UUID.randomUUID().toString();
		}
		
		String message = stringValue(payload.get("message"));
		Map<String, Object> response = new LinkedHashMap<String, Object>();
		response.put("conversationId", conversationId);
		response.put("message", answer(message, payload));
		return response;
	}
	
	@Override
	public String getNamespace() {
		return "v1/kenyaemr-ai";
	}
	
	private Map<String, Object> answer(String message, Map<String, Object> payload) {
		String query = normalize(message);

		if (isShortGreeting(query)) {
			return greetingAnswer(query, payload);
		}

		if (isReportsQuery(query)) {
			return reportsAnswer(query);
		}

		if (isPatientEnrollmentQuestion(query)) {
			return patientEnrollmentAnswer(mapValue(payload.get("patientContext")));
		}
		
		Map<String, Object> program = findProgram(query);
		if (program != null && isProgramKnowledgeQuestion(query)) {
			return programEnrollmentAnswer(query, program);
		}
		if (query.contains("enroll") || query.contains("enrol") || query.contains("program") || query.contains("care panel")) {
			if (isSpecificEnrollmentIntent(query)) {
				return askWhichProgramAnswer();
			}
			return genericEnrollmentAnswer();
		}

		if (isPatientQuestion(query)) {
			return patientAnswer(query, mapValue(payload.get("patientContext")));
		}

		Map<String, Object> registrationFollowUp = registrationFollowUpAnswer(query);
		if (registrationFollowUp != null) {
			return registrationFollowUp;
		}
		
		Map<String, Object> workflow = findWorkflow(query);
		if (workflow != null) {
			Map<String, Object> answer = refineWorkflowAnswer(workflow, query);
			answer.put("mode", "omod-knowledge");
			return answer;
		}
		
		return fallbackAnswer();
	}
	
	private Map<String, Object> programEnrollmentAnswer(String query, Map<String, Object> program) {
		String programName = stringValue(program.get("program"));
		String enrollmentForm = stringValue(program.get("enrollmentForm"));
		List<String> initialForms = stringList(program.get("initialForms"));
		List<String> followUpForms = stringList(program.get("followUpForms"));
		List<String> discontinuationForms = stringList(program.get("discontinuationForms"));
		
		if (containsAny(query, "follow up", "followup", "return visit", "service form", "follow form")) {
			return message(programName + " follow-up forms",
			    followUpForms.isEmpty() ? "No follow-up form is configured for " + programName + "."
			            : "Use " + followUpForms.get(0) + " for " + programName + " follow-up when that service visit is due.",
			    section("Follow-up or service forms", followUpForms), closeSuggestions(programName, "follow-up"));
		}
		
		if (containsAny(query, "discontinue", "discontinuation", "stop program", "exit program", "outcome form")) {
			return message(programName + " discontinuation",
			    discontinuationForms.isEmpty() ? "No discontinuation form is configured for " + programName + "."
			            : "Use " + discontinuationForms.get(0) + " when discontinuing or closing " + programName + " enrollment.",
			    section("Discontinuation or outcome forms", discontinuationForms), closeSuggestions(programName, "discontinuation"));
		}
		
		if (containsAny(query, "history", "enrolled on", "status")) {
			return message(programName + " enrollment history",
			    "Open Patient chart > Care Panel, then select the " + programName
			            + " tab. The panel summary shows enrollment history and current program context when configured.",
			    null, closeSuggestions(programName, "history"));
		}
		
		if (containsAny(query, "what next", "next after", "after enrollment", "after enrolment", "initial", "first visit")) {
			List<String> nextForms = initialForms.isEmpty() ? followUpForms : initialForms;
			return message("Next step after " + programName + " enrollment",
			    nextForms.isEmpty() ? "After enrolling to " + programName
			            + ", open the program tab in Care Panel and continue with the configured service form."
			            : "After enrolling to " + programName + ", open the " + programName + " tab in Care Panel and complete "
			                    + nextForms.get(0) + ".",
			    section("Useful next forms", nextForms), closeSuggestions(programName, "next"));
		}
		
		if (containsAny(query, "how do", "how to", "steps", "process", "workflow")) {
			return fullProgramEnrollmentAnswer(programName, enrollmentForm, initialForms, followUpForms, discontinuationForms);
		}
		
		String nextForm = initialForms.isEmpty() ? (followUpForms.isEmpty() ? "" : followUpForms.get(0)) : initialForms.get(0);
		String answer = programName + ": Care Panel > Program enrollment > Enroll, then fill " + enrollmentForm + ".";
		if (nextForm.length() > 0) {
			answer += " After enrollment, use " + nextForm + " when the first program visit is required.";
		}
		return message(programName + " enrollment form", answer, null, closeSuggestions(programName, "form"));
	}

	private boolean isProgramKnowledgeQuestion(String query) {
		return containsAny(query, "enroll", "enrol", "enrollment", "enrolment", "follow up", "followup", "follow form",
		    "which form", "what form", "form is used", "what next", "next after", "after enrollment", "after enrolment",
		    "history", "status", "discontinue", "discontinuation", "initial", "first visit");
	}

	private boolean isSpecificEnrollmentIntent(String query) {
		return containsAny(query, "follow up", "followup", "follow form", "what next", "next after", "after enrollment",
		    "after enrolment", "history", "status", "discontinue", "discontinuation", "which form", "what form",
		    "form is used");
	}
	
	private Map<String, Object> fullProgramEnrollmentAnswer(String programName, String enrollmentForm, List<String> initialForms,
	        List<String> followUpForms, List<String> discontinuationForms) {
		Map<String, Object> response = message("Enroll patient to " + programName,
		    "Use Care Panel > Program enrollment to enroll the patient to " + programName + ", then complete " + enrollmentForm + ".",
		    null, closeSuggestions(programName, "steps"));
		response.put("steps", Arrays.asList("Open the patient chart and confirm the correct patient.", "Open the Care Panel tab.",
		    "Select Program enrollment.", "Find " + programName + " in the Care Programs table and confirm the patient is Eligible.",
		    "Click Enroll for " + programName + ".", "Complete enrollment date, location, and required enrollment fields.",
		    "Save and confirm the program status changes to Enrolled.",
		    "Open the " + programName + " tab in Care Panel and complete "
		            + (initialForms.isEmpty() ? enrollmentForm : initialForms.get(0)) + " when required."));
		List<Map<String, Object>> sections = new ArrayList<Map<String, Object>>();
		sections.add(section("Required enrollment form", Collections.singletonList(enrollmentForm)));
		addSection(sections, section("Initial forms", initialForms));
		addSection(sections, section("Follow-up or service forms", followUpForms));
		addSection(sections, section("Discontinuation or outcome forms", discontinuationForms));
		response.put("sections", sections);
		return response;
	}

	private Map<String, Object> refineWorkflowAnswer(Map<String, Object> workflow, String query) {
		String id = stringValue(workflow.get("id"));
		if (!id.startsWith("workbook-")) {
			return new LinkedHashMap<String, Object>(workflow);
		}

		String category = firstNonBlank(stringValue(workflow.get("category")), stringValue(workflow.get("title")),
		    "Workflow");
		Map<String, Object> answer = new LinkedHashMap<String, Object>(workflow);
		answer.put("title", friendlyWorkbookTitle(category, query));
		answer.put("answer", friendlyWorkbookAnswer(category, query));
		answer.put("steps", contextualWorkbookSteps(category, query));
		answer.put("sections", contextualWorkbookSections(workflow, query));
		answer.put("suggestions", contextualWorkbookSuggestions(category, query));
		answer.put("sources", Arrays.asList("TaifaCare Complete Test Cases 2026 workbook", "KenyaEMR AI OMOD"));
		return answer;
	}

	private String friendlyWorkbookTitle(String category, String query) {
		if (containsAny(query, "verify", "validation", "check")) {
			return "What to verify in " + category;
		}
		if (containsAny(query, "where", "open", "navigate", "access")) {
			return "Open " + category;
		}
		return category + " workflow";
	}

	private String friendlyWorkbookAnswer(String category, String query) {
		if ("Registration".equalsIgnoreCase(category)) {
			return "Use Registration to search first, verify identity, capture required demographics and identifiers, then save the patient record.";
		}
		if ("Triage".equalsIgnoreCase(category)) {
			return "Use Triage to capture the patient's initial clinical state before consultation, including vitals, complaints, and required screening fields.";
		}
		if ("Consultation".equalsIgnoreCase(category)) {
			return "Use Consultation to review triage, record history and examination, add diagnoses, place orders, and save the clinical encounter.";
		}
		if ("Laboratory".equalsIgnoreCase(category) || "DATAFIKE Laboratory".equalsIgnoreCase(category)) {
			return "Use Laboratory to receive lab requests, collect or accept samples, process tests, enter results, and confirm results return to the patient chart.";
		}
		if ("Pharmacy".equalsIgnoreCase(category) || "DATAFIKE Pharmacy".equalsIgnoreCase(category)) {
			return "Use Pharmacy to review prescriptions, confirm dose and stock, dispense the medicine, and update the patient medication history.";
		}
		if ("Reports".equalsIgnoreCase(category) || "EHR Reports".equalsIgnoreCase(category) || "HIV Reports".equalsIgnoreCase(category)
		        || "DATAFIKE Reports".equalsIgnoreCase(category)) {
			return "Open reports from the 3x3 KenyaEMR Modules launcher, choose Reports, select the report tab, enter parameters, and request the report.";
		}
		return "Use " + category + " to complete the selected workflow, save the record, and confirm the expected result is visible in TaifaCare.";
	}

	private List<String> contextualWorkbookSteps(String category, String query) {
		if ("Registration".equalsIgnoreCase(category)) {
			return Arrays.asList("Open Registration.", "Search first to avoid duplicates.",
			    "Choose the correct identification type and enter the identifier.", "Complete registry, SHA, or OTP verification when required.",
			    "Capture demographics and contacts, then save.");
		}
		if ("Triage".equalsIgnoreCase(category)) {
			return Arrays.asList("Open the patient from the triage queue.", "Confirm the active visit.",
			    "Record vitals and presenting complaints.", "Complete required screening questions.", "Save and confirm the encounter appears in the chart.");
		}
		if ("Consultation".equalsIgnoreCase(category)) {
			return Arrays.asList("Open the patient chart from consultation.", "Review triage and recent encounters.",
			    "Open the correct clinical form.", "Record assessment, diagnosis, plan, and orders.", "Save and confirm the encounter appears in visit history.");
		}
		if ("Laboratory".equalsIgnoreCase(category) || "DATAFIKE Laboratory".equalsIgnoreCase(category)) {
			return Arrays.asList("Open Laboratory from the workflow or module launcher.", "Find the pending request or create the lab order.",
			    "Collect or accept the sample when required.", "Enter or approve the test result.", "Confirm the result is visible in the patient chart.");
		}
		if ("Pharmacy".equalsIgnoreCase(category) || "DATAFIKE Pharmacy".equalsIgnoreCase(category)) {
			return Arrays.asList("Open the dispensing or pharmacy workflow.", "Find the patient or prescription.",
			    "Review medication, dose, duration, and stock.", "Enter dispense details.", "Save and confirm medication history updates.");
		}
		if ("Reports".equalsIgnoreCase(category) || "EHR Reports".equalsIgnoreCase(category) || "HIV Reports".equalsIgnoreCase(category)
		        || "DATAFIKE Reports".equalsIgnoreCase(category)) {
			return Arrays.asList("Open the 3x3 KenyaEMR Modules launcher.", "Select Reports.",
			    "Choose the correct report tab and report name.", "Enter the required date range or parameters.",
			    "Request the report and check Queue or Finished for output.");
		}
		return Arrays.asList("Open the relevant module or patient chart workflow.", "Confirm the correct patient, visit, or report context.",
		    "Complete the required fields.", "Save, submit, request, or generate as required.", "Confirm the expected result is visible.");
	}

	private List<Map<String, Object>> contextualWorkbookSections(Map<String, Object> workflow, String query) {
		List<Map<String, Object>> sections = new ArrayList<Map<String, Object>>();
		for (Map<String, Object> section : mapList(workflow.get("sections"))) {
			String title = stringValue(section.get("title"));
			List<String> items = stringList(section.get("items"));
			if (items.isEmpty()) {
				continue;
			}
			if (title.toLowerCase().contains("representative")) {
				items = matchingKnowledgeItems(items, query);
				title = "Useful examples";
			} else {
				items = limit(items, 8);
			}
			addSection(sections, section(title, items));
		}
		return sections;
	}

	private List<String> matchingKnowledgeItems(List<String> items, String query) {
		List<String> matches = new ArrayList<String>();
		for (String item : items) {
			String cleaned = simplifyKnowledgeItem(item);
			if (matchesQuery(cleaned, query)) {
				matches.add(cleaned);
			}
		}
		if (matches.isEmpty()) {
			for (String item : items) {
				matches.add(simplifyKnowledgeItem(item));
				if (matches.size() >= 4) {
					break;
				}
			}
		}
		return limit(unique(matches), 5);
	}

	private String simplifyKnowledgeItem(String item) {
		return stringValue(item).replace("Navigate to lab module; Access", "Open").replace("Verify functionality. Expected:", "Expected:")
		        .replace(".. Expected:", ". Expected:").replace("; Perform", " and").replace("; Verify functionality", "").trim();
	}

	private boolean matchesQuery(String item, String query) {
		String normalizedItem = normalize(item);
		int matches = 0;
		for (String token : query.split(" ")) {
			if (token.length() > 3 && normalizedItem.contains(token)) {
				matches++;
			}
		}
		return matches > 0;
	}

	private List<String> contextualWorkbookSuggestions(String category, String query) {
		if ("Registration".equalsIgnoreCase(category)) {
			return Arrays.asList("Do you want the emergency registration steps?", "Should I explain OTP verification?");
		}
		if ("Laboratory".equalsIgnoreCase(category) || "DATAFIKE Laboratory".equalsIgnoreCase(category)) {
			return Arrays.asList("Do you want to enter a lab result?", "Do you want to view patient lab results?");
		}
		if ("Pharmacy".equalsIgnoreCase(category) || "DATAFIKE Pharmacy".equalsIgnoreCase(category)) {
			return Arrays.asList("Do you want to dispense a prescription?", "Do you want to view medication history?");
		}
		if ("Reports".equalsIgnoreCase(category) || "EHR Reports".equalsIgnoreCase(category) || "HIV Reports".equalsIgnoreCase(category)
		        || "DATAFIKE Reports".equalsIgnoreCase(category)) {
			return Arrays.asList("Do you want to run MOH 731?", "Do you want Active on ART Patients Linelist?");
		}
		return Arrays.asList("Do you want the step-by-step process?", "Do you want the checks for this workflow?");
	}
	
	private Map<String, Object> genericEnrollmentAnswer() {
		Map<String, Object> response = message("Program enrollment from Care Panel",
		    "Open Patient chart > Care Panel > Program enrollment. Select Enroll only when the target program is Eligible.",
		    null, Arrays.asList("How do I enroll a patient to HIV?", "Which follow-up form is used for NCD?"));
		List<String> items = new ArrayList<String>();
		for (Map<String, Object> program : getProgramEnrollments()) {
			items.add(stringValue(program.get("program")) + ": " + stringValue(program.get("enrollmentForm")));
		}
		response.put("sections", Collections.singletonList(section("Program enrollment forms", items)));
		return response;
	}

	private Map<String, Object> reportsAnswer(String query) {
		if (containsAny(query, "active on art", "art patients linelist", "art linelist")) {
			Map<String, Object> response = message("Run Active on ART Patients Linelist",
			    "Open the 3x3 KenyaEMR Modules launcher, choose Reports, open the HIV tab, then request Active on ART Patients Linelist for the required date range.",
			    null, Arrays.asList("Do you want to request MOH 731?", "Do you want to find Viral Load and CD4 pending results?"));
			response.put("steps", Arrays.asList("Open the 3x3 KenyaEMR Modules launcher.", "Select Reports.", "Open the HIV tab.",
			    "Select Active on ART Patients Linelist.", "Enter the start and end date.", "Click Request and check Queue or Finished."));
			response.put("sources", Arrays.asList("KenyaEMR Modules launcher", "TaifaCare Reports workflow knowledge"));
			return response;
		}
		if (containsAny(query, "moh 731", "731")) {
			Map<String, Object> response = message("Request MOH 731",
			    "Open Reports from the 3x3 launcher, go to the HIV report area, choose MOH 731 or Revised MOH 731, enter the reporting period, then request the report.",
			    null, Arrays.asList("Do you want Active on ART Patients Linelist?", "Where do I find HIV reports?"));
			response.put("steps", Arrays.asList("Open the 3x3 KenyaEMR Modules launcher.", "Select Reports.", "Open the HIV tab.",
			    "Select MOH 731 or Revised MOH 731.", "Enter the required reporting dates.", "Click Request and open the finished report."));
			response.put("sources", Arrays.asList("KenyaEMR Modules launcher", "TaifaCare Reports workflow knowledge"));
			return response;
		}
		if (containsAny(query, "hiv report", "hiv reports", "where do i find hiv")) {
			Map<String, Object> response = message("Find HIV reports",
			    "Open the 3x3 KenyaEMR Modules launcher, select Reports, then open the HIV tab. That is where HIV line lists, MOH 731, HTS, viral load, CD4, and ART reports are grouped.",
			    section("Common HIV reports", Arrays.asList("MOH 731 / Revised MOH 731", "Active on ART Patients Linelist",
			        "HTS Register", "Viral Load and CD4 Lab requests pending Results", "ART Drugs")),
			    Arrays.asList("Do you want to run Active on ART Patients Linelist?", "Do you want to request MOH 731?"));
			response.put("sources", Arrays.asList("KenyaEMR Modules launcher", "TaifaCare Reports workflow knowledge"));
			return response;
		}
		Map<String, Object> reportsWorkflow = findWorkflowById("reports");
		if (reportsWorkflow != null) {
			Map<String, Object> answer = new LinkedHashMap<String, Object>(reportsWorkflow);
			answer.put("mode", "omod-knowledge");
			return answer;
		}
		return fallbackAnswer();
	}
	
	private Map<String, Object> fallbackAnswer() {
		return message("How can I help?",
		    "Ask me about a patient chart or a TaifaCare workflow, and I will answer only that topic.",
		    null, Arrays.asList("What would you like help with next?"));
	}

	private Map<String, Object> greetingAnswer(String query, Map<String, Object> payload) {
		String user = getUserDisplay(payload);
		String title;
		if (containsAny(query, "thank", "thanks", "asante", "merci")) {
			title = user.length() == 0 ? "You are welcome" : "You are welcome, " + user;
		} else {
			title = timeGreeting() + (user.length() == 0 ? "" : ", " + user);
		}
		Map<String, Object> response = message(title,
		    "How can I help?", null,
		    Arrays.asList("This patient summary", "Where do I open reports?", "How do I enroll a patient to HIV?"));
		response.put("sources", Arrays.asList("KenyaEMR AI OMOD", "Built-in greeting knowledge"));
		return response;
	}

	private Map<String, Object> registrationFollowUpAnswer(String query) {
		if (containsAny(query, "start visit after registration", "start a visit after registration", "after registration start visit",
		    "visit after registration")) {
			Map<String, Object> response = message("Start a visit after registration",
			    "After registering a patient, open the patient chart and start an active visit before clinical services are recorded.",
			    null, Arrays.asList("How do I queue the patient after starting a visit?", "How do I open the clinical encounter?"));
			response.put("steps", Arrays.asList("Open or search for the newly registered patient.", "Confirm the correct patient chart.",
			    "Start or check in the patient visit from the patient chart or queue workflow.", "Select the correct visit type and location.",
			    "Save and confirm the patient shows an Active Visit badge."));
			response.put("sources", Arrays.asList("KenyaEMR AI OMOD", "Built-in TaifaCare registration workflow"));
			return response;
		}

		if (containsAny(query, "emergency registration", "emergency register", "emergency patient", "unknown patient")) {
			Map<String, Object> response = message("Emergency registration",
			    "For emergency registration, capture the minimum safe identity details first, avoid duplicates where possible, then complete the full demographics later.",
			    null, Arrays.asList("How do I start a visit after registration?", "How do I update patient demographics later?"));
			response.put("steps", Arrays.asList("Search first using any available identifier, phone number, or name.",
			    "If no match is found and care cannot wait, create the emergency registration record.",
			    "Capture the required minimum demographics and temporary identifiers used by the facility.",
			    "Start the visit and continue the emergency care workflow.", "Update full demographics and identifiers as soon as reliable details are available."));
			response.put("sources", Arrays.asList("KenyaEMR AI OMOD", "Built-in TaifaCare registration workflow"));
			return response;
		}

		return null;
	}

	private Map<String, Object> patientAnswer(String query, Map<String, Object> patientContext) {
		if (patientContext.isEmpty() || mapValue(patientContext.get("patient")).isEmpty()) {
			Map<String, Object> response = message("Patient summary",
			    "Open a patient chart first, then ask for a patient summary.", null,
			    Arrays.asList("Open chart", "Where do I open reports?"));
			response.put("steps", Arrays.asList("Search for a patient.", "Open the patient chart.", "Ask for the patient summary again."));
			response.put("sources", Arrays.asList("Current browser route", "OpenMRS REST patient endpoint", "KenyaEMR AI OMOD"));
			return response;
		}

		if (containsAny(query, "last triage", "latest triage", "triage done")) {
			return lastTriageAnswer(patientContext);
		}
		if (containsAny(query, "last lab", "latest lab", "last result", "latest result", "lab result", "labs", "laboratory", "cd4",
		    "viral load")) {
			return patientSectionAnswer("Labs", labItems(patientContext), "No lab orders or results returned",
			    Arrays.asList("Do you want to see this patient's full summary?"),
			    Arrays.asList("Frontend patient context", "OpenMRS REST observation endpoint", "KenyaEMR AI OMOD"));
		}
		if (containsAny(query, "last drug", "latest drug", "last medication", "latest medication", "last medicine", "dispensed",
		    "medication", "medicine", "prescription", "drug order")) {
			return patientSectionAnswer("Medications", medicationItems(patientContext), "No medication orders returned",
			    Arrays.asList("Do you want to check this patient's labs?"),
			    Arrays.asList("Frontend patient context", "OpenMRS REST order endpoint", "KenyaEMR AI OMOD"));
		}
		if (containsAny(query, "vital", "vitals", "blood pressure", "bp", "temperature", "weight", "height", "pulse", "spo2",
		    "oxygen")) {
			return patientSectionAnswer("Vitals", vitalItems(patientContext), "No vitals returned",
			    Arrays.asList("Do you want the last triage details?"),
			    Arrays.asList("Frontend patient context", "OpenMRS REST observation endpoint", "KenyaEMR AI OMOD"));
		}
		if (containsAny(query, "condition", "diagnosis", "problem")) {
			return patientSectionAnswer("Conditions", conditionItems(patientContext), "No conditions returned",
			    Arrays.asList("Do you want this patient's allergies too?"),
			    Arrays.asList("Frontend patient context", "OpenMRS REST condition endpoint", "KenyaEMR AI OMOD"));
		}
		if (containsAny(query, "allergy", "allergies", "allergic")) {
			return patientSectionAnswer("Allergies", allergyItems(patientContext), "No allergies returned",
			    Arrays.asList("Do you want this patient's medications too?"),
			    Arrays.asList("Frontend patient context", "OpenMRS REST allergy endpoint", "KenyaEMR AI OMOD"));
		}
		if (containsAny(query, "complaint", "complaints", "presenting complaint")) {
			return patientSectionAnswer("Complaints", visibleSummaryItems(patientContext, "complaints"), "No complaints returned",
			    Arrays.asList("Do you want the consultation or triage details?"),
			    Arrays.asList("Frontend patient context", "OpenMRS REST encounter endpoint", "KenyaEMR AI OMOD"));
		}
		if (containsAny(query, "active visit", "current visit", "visit status")) {
			Map<String, Object> response = message("Active visit", activeVisitLine(patientContext), null,
			    Arrays.asList("This patient summary", "Last triage for this patient"));
			response.put("sources", Arrays.asList("Frontend patient context", "OpenMRS REST visit endpoint", "KenyaEMR AI OMOD"));
			return response;
		}

		return patientSummaryAnswer(patientContext);
	}

	private boolean isPatientEnrollmentQuestion(String query) {
		return containsAny(query, "enrollment this patient", "enrolment this patient", "enrollment of this patient",
		    "enrolment of this patient", "program this patient", "programs this patient", "which program is this patient",
		    "what program is this patient", "patient enrolled", "patient enrolment", "patient enrollment");
	}

	private Map<String, Object> patientEnrollmentAnswer(Map<String, Object> patientContext) {
		if (patientContext.isEmpty() || mapValue(patientContext.get("patient")).isEmpty()) {
			Map<String, Object> response = message("Patient program enrollment",
			    "Open a patient chart first, then ask which programs the patient is enrolled in.", null,
			    Arrays.asList("Open chart", "How do I enroll a patient to HIV?"));
			response.put("sources", Arrays.asList("Current browser route", "OpenMRS REST patient endpoint", "KenyaEMR AI OMOD"));
			return response;
		}

		List<String> enrollments = new ArrayList<String>();
		for (Map<String, Object> encounter : mapList(patientContext.get("encounters"))) {
			String name = encounterName(encounter);
			if (name.toLowerCase().contains("enrollment") || name.toLowerCase().contains("enrolment")) {
				enrollments.add(dateValue(encounter.get("encounterDatetime")) + " " + name + " at "
				        + displayValue(encounter.get("location"), "unknown location"));
			}
		}

		Map<String, Object> response = message("Patient program enrollment",
		    enrollments.isEmpty()
		            ? "No program enrollment encounter was returned in the current patient context. To confirm current status, open Care Panel > Program enrollment."
		            : "These program enrollment records were returned for this patient.",
		    sectionWithFallback("Enrollment records", unique(enrollments), "No enrollment records returned"),
		    Arrays.asList("Do you want to open Care Panel enrollment steps?", "Do you want this patient's full summary?"));
		response.put("sources", Arrays.asList("Frontend patient context", "OpenMRS REST encounter endpoint", "KenyaEMR AI OMOD"));
		response.put("mode", "omod-patient-context");
		return response;
	}

	private Map<String, Object> patientSummaryAnswer(Map<String, Object> patientContext) {
		Map<String, Object> response = message("Patient chart context", patientHeader(patientContext), null,
		    Arrays.asList("Last triage for this patient", "Show this patient's labs", "Show this patient's medications"));
		response.put("steps", Arrays.asList("Received patient context from the frontend.",
		    "Returned read-only guidance without performing any write action."));
		List<Map<String, Object>> sections = new ArrayList<Map<String, Object>>();
		sections.add(sectionWithFallback("Recent encounters", encounterItems(patientContext), "No encounters returned"));
		sections.add(sectionWithFallback("Complaints", visibleSummaryItems(patientContext, "complaints"), "No complaints returned"));
		sections.add(sectionWithFallback("Vitals", vitalItems(patientContext), "No vitals returned"));
		sections.add(sectionWithFallback("Conditions", conditionItems(patientContext), "No conditions returned"));
		sections.add(sectionWithFallback("Allergies", allergyItems(patientContext), "No allergies returned"));
		sections.add(sectionWithFallback("Medications", medicationItems(patientContext), "No medication orders returned"));
		sections.add(sectionWithFallback("Labs", labItems(patientContext), "No lab orders or results returned"));
		response.put("sections", sections);
		response.put("sources", Arrays.asList("Frontend patient context", "OpenMRS REST patient endpoint",
		    "OpenMRS REST encounter endpoint", "KenyaEMR AI OMOD"));
		response.put("mode", "omod-patient-context");
		return response;
	}

	private Map<String, Object> lastTriageAnswer(Map<String, Object> patientContext) {
		Map<String, Object> triage = latestEncounter(patientContext, "triage");
		if (triage.isEmpty()) {
			Map<String, Object> response = message("Last triage", "No triage encounter was returned for this patient.", null,
			    Arrays.asList("This patient summary", "Show this patient's vitals"));
			response.put("sources", Arrays.asList("Frontend patient context", "OpenMRS REST encounter endpoint", "KenyaEMR AI OMOD"));
			return response;
		}
		String answer = "Last triage was done on " + dateValue(triage.get("encounterDatetime")) + " at "
		        + displayValue(triage.get("location"), "unknown location") + ".";
		Map<String, Object> response = message("Last triage", answer, null,
		    Arrays.asList("Show this patient's vitals", "This patient summary"));
		List<String> observations = allObsItems(mapList(triage.get("obs")));
		if (!observations.isEmpty()) {
			response.put("sections", Collections.singletonList(section("Triage observations", observations)));
		}
		response.put("sources", Arrays.asList("Frontend patient context", "OpenMRS REST encounter endpoint", "KenyaEMR AI OMOD"));
		response.put("mode", "omod-patient-context");
		return response;
	}

	private Map<String, Object> patientSectionAnswer(String title, List<String> items, String fallback, List<String> suggestions,
	        List<String> sources) {
		String answer = items.isEmpty() ? fallback : "Here " + ("Allergies".equals(title) ? "are" : "are") + " the "
		        + title.toLowerCase() + " returned for this patient.";
		Map<String, Object> response = message(title, answer, sectionWithFallback(title, items, fallback), suggestions);
		response.put("sources", sources);
		response.put("mode", "omod-patient-context");
		return response;
	}
	
	private Map<String, Object> message(String title, String answer, Map<String, Object> section, List<String> suggestions) {
		Map<String, Object> response = new LinkedHashMap<String, Object>();
		response.put("title", title);
		response.put("answer", answer);
		if (section != null) {
			response.put("sections", Collections.singletonList(section));
		}
		response.put("suggestions", suggestions);
		response.put("sources", Arrays.asList("KenyaEMR AI OMOD", "Packaged workflow knowledge"));
		response.put("mode", "omod-knowledge");
		return response;
	}
	
	private Map<String, Object> section(String title, List<String> items) {
		if (items == null || items.isEmpty()) {
			return null;
		}
		Map<String, Object> section = new LinkedHashMap<String, Object>();
		section.put("title", title);
		section.put("items", items);
		return section;
	}
	
	private void addSection(List<Map<String, Object>> sections, Map<String, Object> section) {
		if (section != null) {
			sections.add(section);
		}
	}
	
	private List<String> suggestions(String programName) {
		return Arrays.asList("What next after " + programName + " enrollment?",
		    "Which follow-up form is used for " + programName + "?");
	}

	private List<String> closeSuggestions(String programName, String intent) {
		if ("follow-up".equals(intent)) {
			return Arrays.asList("Do you want the " + programName + " enrollment steps?", "Anything else I can help with?");
		}
		if ("discontinuation".equals(intent)) {
			return Arrays.asList("Do you want the " + programName + " follow-up form?", "Anything else I can help with?");
		}
		if ("history".equals(intent)) {
			return Arrays.asList("Do you want to know the next form for " + programName + "?", "Anything else I can help with?");
		}
		if ("next".equals(intent)) {
			return Arrays.asList("Do you want the follow-up form for " + programName + "?", "Anything else I can help with?");
		}
		return Arrays.asList("Do you want the next step for " + programName + "?", "Anything else I can help with?");
	}

	private Map<String, Object> askWhichProgramAnswer() {
		Map<String, Object> response = message("Which program?",
		    "Please tell me the program name so I can answer the enrollment question correctly.",
		    section("Programs I know", programNames()),
		    Arrays.asList("How do I enroll a patient to HIV?", "Which follow-up form is used for NCD?"));
		response.put("sources", Arrays.asList("KenyaEMR AI OMOD", "Packaged program enrollment knowledge"));
		return response;
	}

	private List<String> programNames() {
		List<String> names = new ArrayList<String>();
		for (Map<String, Object> program : getProgramEnrollments()) {
			names.add(stringValue(program.get("program")));
		}
		return names;
	}

	private boolean isPatientQuestion(String query) {
		return containsAny(query, "summary", "summarize", "patient summary", "this patient", "patient context", "chart context",
		    "patient chart", "last triage", "latest triage", "triage done", "active visit", "current visit", "visit status",
		    "vital", "vitals", "blood pressure", "bp", "temperature", "weight", "height", "pulse", "spo2", "oxygen",
		    "condition", "diagnosis", "problem", "allergy", "allergies", "allergic", "complaint", "complaints",
		    "medication", "medicine", "prescription", "drug", "dispensed", "lab", "laboratory", "result", "cd4",
		    "viral load");
	}

	private boolean isShortGreeting(String query) {
		if (query.length() == 0 || query.split(" ").length > 6) {
			return false;
		}
		return containsAny(query, "hi", "hii", "hy", "helo", "hello", "hey", "hallo", "good morning", "good afternoon", "good evening",
		    "morning", "afternoon", "evening", "mambo", "sasa", "habari", "niaje", "how are you", "bonjour", "bonsoir",
		    "salut", "coucou", "thanks", "thank", "asante", "merci");
	}

	private String timeGreeting() {
		int hour = LocalTime.now().getHour();
		if (hour < 12) {
			return "Good morning";
		}
		if (hour < 17) {
			return "Good afternoon";
		}
		return "Good evening";
	}

	private String getUserDisplay(Map<String, Object> payload) {
		Map<String, Object> userContext = mapValue(payload.get("userContext"));
		String direct = firstNonBlank(stringValue(userContext.get("display")), stringValue(userContext.get("name")),
		    stringValue(userContext.get("username")));
		if (direct.length() > 0) {
			return direct;
		}
		Map<String, Object> user = mapValue(userContext.get("user"));
		String userDisplay = firstNonBlank(stringValue(user.get("display")), stringValue(user.get("username")));
		if (userDisplay.length() > 0) {
			return userDisplay;
		}
		return firstNonBlank(displayValue(userContext.get("person"), ""), displayValue(user.get("person"), ""));
	}

	private String patientHeader(Map<String, Object> patientContext) {
		Map<String, Object> patient = mapValue(patientContext.get("patient"));
		Map<String, Object> person = mapValue(patient.get("person"));
		String name = firstNonBlank(stringValue(person.get("display")), stringValue(patient.get("display")), "Unknown patient");
		String gender = firstNonBlank(stringValue(person.get("gender")), "unknown");
		String age = firstNonBlank(stringValue(person.get("age")), "unknown");
		List<String> identifiers = new ArrayList<String>();
		for (Map<String, Object> identifier : mapList(patient.get("identifiers"))) {
			String value = stringValue(identifier.get("identifier"));
			if (value.length() > 0) {
				identifiers.add(displayValue(identifier.get("identifierType"), "Identifier") + ": " + value);
			}
		}
		return "Patient: " + name + ". Gender: " + gender + ". Age: " + age + ". Identifiers: "
		        + (identifiers.isEmpty() ? "none returned" : join(identifiers, ", ")) + ". Active visit: "
		        + activeVisitLine(patientContext) + ".";
	}

	private String activeVisitLine(Map<String, Object> patientContext) {
		Map<String, Object> visit = latestMap(mapList(patientContext.get("activeVisits")), "startDatetime");
		if (visit.isEmpty()) {
			return "no active visit returned";
		}
		return dateValue(visit.get("startDatetime")) + " at " + displayValue(visit.get("location"), "unknown location");
	}

	private List<String> encounterItems(Map<String, Object> patientContext) {
		List<String> items = new ArrayList<String>();
		List<Map<String, Object>> encounters = mapList(patientContext.get("encounters"));
		Collections.sort(encounters, new java.util.Comparator<Map<String, Object>>() {
			@Override
			public int compare(Map<String, Object> left, Map<String, Object> right) {
				return stringValue(right.get("encounterDatetime")).compareTo(stringValue(left.get("encounterDatetime")));
			}
		});
		for (Map<String, Object> encounter : encounters) {
			String name = encounterName(encounter);
			if (name.toLowerCase().contains("drug order") || name.toLowerCase().contains("lab order")) {
				continue;
			}
			items.add(dateValue(encounter.get("encounterDatetime")) + " " + name + " at "
			        + displayValue(encounter.get("location"), "unknown location"));
			if (items.size() >= 10) {
				break;
			}
		}
		return unique(items);
	}

	private List<String> visibleSummaryItems(Map<String, Object> patientContext, String key) {
		Map<String, Object> visibleSummary = mapValue(patientContext.get("visibleSummary"));
		List<String> items = new ArrayList<String>();
		for (String item : stringList(visibleSummary.get(key))) {
			String cleaned = cleanClinicalLine(item, key);
			if (cleaned.length() > 0) {
				items.add(cleaned);
			}
		}
		return unique(items);
	}

	private List<String> vitalItems(Map<String, Object> patientContext) {
		List<String> items = new ArrayList<String>();
		items.addAll(visibleSummaryItems(patientContext, "vitals"));
		items.addAll(obsItems(mapList(patientContext.get("visibleVitals")), true));
		items.addAll(obsItems(mapList(patientContext.get("observations")), true));
		for (Map<String, Object> encounter : mapList(patientContext.get("encounters"))) {
			items.addAll(obsItems(mapList(encounter.get("obs")), true));
		}
		return limit(unique(items), 12);
	}

	private List<String> conditionItems(Map<String, Object> patientContext) {
		List<String> items = new ArrayList<String>();
		items.addAll(visibleSummaryItems(patientContext, "conditions"));
		for (Map<String, Object> condition : mapList(patientContext.get("conditions"))) {
			String text = firstNonBlank(displayValue(condition.get("condition"), ""), stringValue(condition.get("display")));
			if (text.length() > 0) {
				items.add(cleanClinicalLine(text, "conditions"));
			}
		}
		return limit(unique(items), 10);
	}

	private List<String> allergyItems(Map<String, Object> patientContext) {
		List<String> items = new ArrayList<String>();
		items.addAll(visibleSummaryItems(patientContext, "allergies"));
		for (Map<String, Object> allergy : mapList(patientContext.get("allergies"))) {
			Map<String, Object> allergen = mapValue(allergy.get("allergen"));
			String name = firstNonBlank(displayValue(allergen.get("codedAllergen"), ""),
			    stringValue(allergen.get("nonCodedAllergen")), stringValue(allergy.get("display")));
			String severity = displayValue(allergy.get("severity"), "");
			List<String> reactions = new ArrayList<String>();
			for (Map<String, Object> reaction : mapList(allergy.get("reaction"))) {
				String reactionText = displayValue(reaction.get("reaction"), "");
				if (reactionText.length() > 0) {
					reactions.add(reactionText);
				}
			}
			String text = cleanClinicalLine(join(Arrays.asList(name, severity, join(reactions, ", ")), " "), "allergies");
			if (text.length() > 0) {
				items.add(text);
			}
		}
		return limit(unique(items), 10);
	}

	private List<String> medicationItems(Map<String, Object> patientContext) {
		List<String> items = new ArrayList<String>();
		for (Map<String, Object> order : mapList(patientContext.get("orders"))) {
			if (orderKind(order).equals("drug") && !"DISCONTINUE".equalsIgnoreCase(stringValue(order.get("action")))) {
				items.add(orderLine(order));
			}
		}
		if (items.isEmpty()) {
			for (String item : visibleSummaryItems(patientContext, "medications")) {
				if (looksLikeMedication(item)) {
					items.add(item);
				}
			}
		}
		return limit(unique(items), 10);
	}

	private List<String> labItems(Map<String, Object> patientContext) {
		List<String> items = new ArrayList<String>();
		for (Map<String, Object> order : mapList(patientContext.get("orders"))) {
			if (orderKind(order).equals("lab") && !"DISCONTINUE".equalsIgnoreCase(stringValue(order.get("action")))) {
				items.add(orderLine(order));
			}
		}
		items.addAll(obsItems(mapList(patientContext.get("observations")), false));
		for (Map<String, Object> encounter : mapList(patientContext.get("encounters"))) {
			items.addAll(obsItems(mapList(encounter.get("obs")), false));
		}
		if (items.isEmpty()) {
			for (String item : visibleSummaryItems(patientContext, "labs")) {
				if (looksLikeLab(item)) {
					items.add(item);
				}
			}
		}
		return limit(unique(items), 10);
	}

	private boolean looksLikeMedication(String item) {
		String text = stringValue(item).toLowerCase();
		return containsAny(text, "tablet", "capsule", "syrup", "injection", "oral", "once daily", "twice daily", "dose",
		    "paracetamol", "amoxicillin", "drug", "medicine", "medication");
	}

	private boolean looksLikeLab(String item) {
		String text = stringValue(item).toLowerCase();
		return containsAny(text, "lab", "test", "result", "cd4", "viral load", "hemoglobin", "creatinine", "malaria",
		    "acetaminophen", "level");
	}

	private List<String> obsItems(List<Map<String, Object>> observations, boolean vitalsOnly) {
		List<String> items = new ArrayList<String>();
		for (Map<String, Object> obs : observations) {
			String text = obsLine(obs);
			String label = obsLabel(obs).toLowerCase();
			boolean vital = containsAny(label, "blood pressure", "systolic", "diastolic", "pulse", "heart rate", "temperature",
			    "respiratory", "spo2", "oxygen", "weight", "height", "bmi", "bp");
			boolean lab = containsAny(label, "lab", "laboratory", "cd4", "viral load", "hemoglobin", "creatinine", "malaria",
			    "acetaminophen", "level", "glucose", "hiv test", "test result");
			if ((vitalsOnly && vital) || (!vitalsOnly && lab && !vital)) {
				items.add(text);
			}
		}
		return items;
	}

	private List<String> allObsItems(List<Map<String, Object>> observations) {
		List<String> items = new ArrayList<String>();
		for (Map<String, Object> obs : observations) {
			String text = obsLine(obs);
			if (text.length() > 0) {
				items.add(text);
			}
		}
		return limit(unique(items), 10);
	}

	private String obsLine(Map<String, Object> obs) {
		String label = obsLabel(obs);
		String value = displayValue(obs.get("value"), "");
		return cleanClinicalLine(value.length() > 0 ? label + ": " + value : label, "obs");
	}

	private String obsLabel(Map<String, Object> obs) {
		return firstNonBlank(displayValue(obs.get("concept"), ""), stringValue(obs.get("display")), "Observation");
	}

	private String orderLine(Map<String, Object> order) {
		String name = firstNonBlank(displayValue(order.get("drug"), ""), displayValue(order.get("concept"), ""),
		    stringValue(order.get("display")), "Order");
		String dose = join(Arrays.asList(stringValue(order.get("dose")), displayValue(order.get("doseUnits"), "")), " ");
		String frequency = displayValue(order.get("frequency"), "");
		String details = join(Arrays.asList(dose, frequency), " ");
		return cleanClinicalLine(join(Arrays.asList(dateValue(order.get("dateActivated")),
		    stringValue(order.get("action")).length() > 0 ? "(" + stringValue(order.get("action")) + ")" : "", name, details), " "),
		    "order");
	}

	private String orderKind(Map<String, Object> order) {
		String text = join(Arrays.asList(stringValue(order.get("display")), displayValue(order.get("orderType"), ""),
		    displayValue(order.get("concept"), ""), displayValue(order.get("drug"), ""), stringValue(order.get("accessionNumber")),
		    stringValue(order.get("orderNumber"))), " ").toLowerCase();
		if (!mapValue(order.get("drug")).isEmpty() || containsAny(text, "drug", "medication", "medicine", "pharmacy")) {
			return "drug";
		}
		if (containsAny(text, "lab", "laboratory", "test", "cd4", "viral load", "level")) {
			return "lab";
		}
		return "other";
	}

	private Map<String, Object> latestEncounter(Map<String, Object> patientContext, String namePart) {
		Map<String, Object> best = new LinkedHashMap<String, Object>();
		for (Map<String, Object> encounter : mapList(patientContext.get("encounters"))) {
			if (encounterName(encounter).toLowerCase().contains(namePart)
			        && (best.isEmpty() || stringValue(encounter.get("encounterDatetime"))
			                .compareTo(stringValue(best.get("encounterDatetime"))) > 0)) {
				best = encounter;
			}
		}
		return best;
	}

	private String encounterName(Map<String, Object> encounter) {
		return firstNonBlank(displayValue(encounter.get("encounterType"), ""), displayValue(encounter.get("form"), ""),
		    stringValue(encounter.get("display")), "Encounter");
	}

	private Map<String, Object> latestMap(List<Map<String, Object>> items, String dateKey) {
		Map<String, Object> best = new LinkedHashMap<String, Object>();
		for (Map<String, Object> item : items) {
			if (best.isEmpty() || stringValue(item.get(dateKey)).compareTo(stringValue(best.get(dateKey))) > 0) {
				best = item;
			}
		}
		return best;
	}

	private Map<String, Object> sectionWithFallback(String title, List<String> items, String fallback) {
		List<String> sectionItems = items == null || items.isEmpty() ? Collections.singletonList(fallback) : items;
		return section(title, sectionItems);
	}

	private String cleanClinicalLine(String value, String key) {
		String text = stringValue(value).replaceAll("\\s+", " ").replaceAll("\\s+--$", "").replaceAll("^Comments\\s+", "")
		        .trim();
		if (isNoisyClinicalLine(text)) {
			return "";
		}
		if ("complaints".equals(key)) {
			text = text.replaceAll("\\s+\\d+\\s+\\d{1,2}\\s*[—–\\-?].*$", "").trim();
		}
		if ("conditions".equals(key)) {
			text = text.replaceAll("\\s+\\d{1,2}\\s*[—–\\-?].*$", "").replaceAll("\\s+(Active|Inactive|Resolved)$", "").trim();
		}
		return isNoisyClinicalLine(text) ? "" : text;
	}

	private boolean isNoisyClinicalLine(String text) {
		String value = stringValue(text).trim();
		if (value.length() == 0 || value.length() > 180 || value.matches("^\\d+$") || value.matches("^\\|+$")
		        || value.matches("^[A-Za-z]{1,2}$")) {
			return true;
		}
		String lower = value.toLowerCase();
		return containsAny(lower, "ai assistant", "tasks and chart guidance", "connected", "notifications", "change", "password",
		    "logout", "english", "francais", "super user", "items per page", "page of", "see all", "show:", "sources",
		    "error 404", "sorry there was a problem", "reload this page", "site administrator", "record allergy",
		    "record allergy intolerances", "hiv care", "growth chart", "assign to next queue", "sha not registered",
		    "shanot registered", "actions", "show more", "sticky note", "opd triage", "tasks and chart guidance",
		    "error retrieving hie subscription", "active visit", "triage opd");
	}

	private List<String> unique(List<String> items) {
		List<String> result = new ArrayList<String>();
		Set<String> seen = new HashSet<String>();
		for (String item : items) {
			String text = cleanClinicalLine(item, "unique");
			String key = text.toLowerCase();
			if (text.length() > 0 && !seen.contains(key)) {
				seen.add(key);
				result.add(text);
			}
		}
		return result;
	}

	private List<String> limit(List<String> items, int size) {
		if (items.size() <= size) {
			return items;
		}
		return new ArrayList<String>(items.subList(0, size));
	}

	private String dateValue(Object value) {
		String text = stringValue(value);
		return text.length() >= 10 ? text.substring(0, 10) : "unknown date";
	}

	private String displayValue(Object value, String fallback) {
		if (value instanceof Map) {
			Map<String, Object> map = mapValue(value);
			return firstNonBlank(stringValue(map.get("display")), stringValue(map.get("name")), stringValue(map.get("uuid")),
			    fallback);
		}
		String text = stringValue(value);
		return text.length() == 0 ? fallback : text;
	}

	private String firstNonBlank(String... values) {
		for (String value : values) {
			if (value != null && value.trim().length() > 0) {
				return value.trim();
			}
		}
		return "";
	}

	private String join(List<String> values, String separator) {
		List<String> filtered = new ArrayList<String>();
		for (String value : values) {
			String text = stringValue(value).trim();
			if (text.length() > 0) {
				filtered.add(text);
			}
		}
		StringBuilder builder = new StringBuilder();
		for (int i = 0; i < filtered.size(); i++) {
			if (i > 0) {
				builder.append(separator);
			}
			builder.append(filtered.get(i));
		}
		return builder.toString();
	}

	@SuppressWarnings("unchecked")
	private Map<String, Object> mapValue(Object value) {
		if (value instanceof Map) {
			return (Map<String, Object>) value;
		}
		return new LinkedHashMap<String, Object>();
	}

	@SuppressWarnings("unchecked")
	private List<Map<String, Object>> mapList(Object value) {
		if (value instanceof List) {
			List<Map<String, Object>> maps = new ArrayList<Map<String, Object>>();
			for (Object item : (List<Object>) value) {
				if (item instanceof Map) {
					maps.add((Map<String, Object>) item);
				}
			}
			return maps;
		}
		return new ArrayList<Map<String, Object>>();
	}
	
	private Map<String, Object> findProgram(String query) {
		for (Map<String, Object> program : getProgramEnrollments()) {
			for (String alias : stringList(program.get("aliases"))) {
				if (aliasMatches(query, alias.toLowerCase())) {
					return program;
				}
			}
		}
		return null;
	}

	private boolean aliasMatches(String query, String alias) {
		if (alias.length() <= 3) {
			return hasToken(query, alias);
		}
		return query.contains(alias);
	}

	private boolean hasToken(String query, String token) {
		return query.matches(".*(^|\\s)" + java.util.regex.Pattern.quote(token) + "(\\s|$).*");
	}

	private boolean isReportsQuery(String query) {
		return containsAny(query, "report", "reports", "reporting", "linelist", "line list", "moh 731", "moh 705",
		    "active on art", "viral load report", "cd4 report");
	}

	private Map<String, Object> findWorkflowById(String id) {
		for (Map<String, Object> workflow : getWorkflows()) {
			if (id.equals(stringValue(workflow.get("id")))) {
				return workflow;
			}
		}
		return null;
	}
	
	private Map<String, Object> findWorkflow(String query) {
		Map<String, Object> best = null;
		int bestScore = 0;
		for (Map<String, Object> workflow : getWorkflows()) {
			int score = 0;
			for (String trigger : stringList(workflow.get("triggers"))) {
				if (query.contains(trigger.toLowerCase())) {
					score += trigger.contains(" ") ? 18 : 10;
				}
			}
			if (score > bestScore) {
				bestScore = score;
				best = workflow;
			}
		}
		return bestScore >= 8 ? best : null;
	}
	
	private List<Map<String, Object>> getWorkflows() {
		if (workflows == null) {
			workflows = new ArrayList<Map<String, Object>>();
			workflows.addAll(readKnowledge("knowledge/workflows.json"));
			workflows.addAll(readKnowledge("knowledge/workbook-workflows.json"));
		}
		return workflows;
	}
	
	private List<Map<String, Object>> getProgramEnrollments() {
		if (programEnrollments == null) {
			programEnrollments = readKnowledge("knowledge/program-enrollments.json");
		}
		return programEnrollments;
	}
	
	private List<Map<String, Object>> readKnowledge(String path) {
		try {
			InputStream stream = getClass().getClassLoader().getResourceAsStream(path);
			if (stream == null) {
				return new ArrayList<Map<String, Object>>();
			}
			return objectMapper.readValue(stream, new TypeReference<List<Map<String, Object>>>() {});
		}
		catch (Exception e) {
			throw new IllegalStateException("Unable to read AI knowledge resource " + path, e);
		}
	}
	
	private boolean containsAny(String query, String... values) {
		for (String value : values) {
			if (query.contains(value)) {
				return true;
			}
		}
		return false;
	}
	
	private String normalize(String value) {
		return stringValue(value).toLowerCase().replaceAll("[^a-z0-9]+", " ").replaceAll("\\s+", " ").trim();
	}
	
	@SuppressWarnings("unchecked")
	private List<String> stringList(Object value) {
		if (value instanceof List) {
			List<String> strings = new ArrayList<String>();
			for (Object item : (List<Object>) value) {
				strings.add(stringValue(item));
			}
			return strings;
		}
		return new ArrayList<String>();
	}
	
	private String stringValue(Object value) {
		if (value == null) {
			return "";
		}
		return String.valueOf(value).replace("&amp;", "&").replace("H?pital G?n?ral", "Hôpital Général")
		        .replace("H?pital", "Hôpital").replace("G?n?ral", "Général");
	}
}
