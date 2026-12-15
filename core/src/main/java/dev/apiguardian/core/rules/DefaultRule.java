package dev.apiguardian.core.rules;

import static dev.apiguardian.core.change.Severity.BREAKING;
import static dev.apiguardian.core.change.Severity.RISKY;
import static dev.apiguardian.core.change.Severity.SAFE;

import dev.apiguardian.core.change.Direction;
import dev.apiguardian.core.change.RawChange;
import dev.apiguardian.core.change.Severity;

/**
 * Severity table for every change type. Consumers send requests and read responses, so the same change
 * (e.g. a required property added) is breaking in a request and safe in a response.
 */
public final class DefaultRule implements Rule {

    @Override
    public boolean appliesTo(RawChange c) {
        return true;
    }

    @Override
    public Severity classify(RawChange c) {
        boolean request = c.direction() == Direction.REQUEST;
        return switch (c.type()) {
            case PATH_REMOVED, OPERATION_REMOVED, PARAM_ADDED_REQUIRED, PARAM_BECAME_REQUIRED,
                 PARAM_LOCATION_CHANGED, REQUEST_BODY_ADDED_REQUIRED, REQUEST_BODY_BECAME_REQUIRED,
                 MEDIA_TYPE_REMOVED, RESPONSE_SUCCESS_STATUS_REMOVED, TYPE_CHANGED, FORMAT_CHANGED,
                 PROPERTY_REMOVED_STRICT, SECURITY_REQUIREMENT_ADDED, SECURITY_SCOPE_ADDED -> BREAKING;
            case PATH_ADDED, OPERATION_ADDED, OPERATION_DEPRECATED, OPERATION_UNDEPRECATED, DOC_CHANGED,
                 PARAM_ADDED_OPTIONAL, PARAM_BECAME_OPTIONAL, REQUEST_BODY_ADDED, REQUEST_BODY_BECAME_OPTIONAL,
                 MEDIA_TYPE_ADDED, RESPONSE_STATUS_REMOVED, PROPERTY_ADDED_OPTIONAL,
                 SECURITY_REQUIREMENT_REMOVED -> SAFE;
            case OPERATION_ID_CHANGED, PARAM_REMOVED, REQUEST_BODY_REMOVED, RESPONSE_STATUS_ADDED,
                 DEFAULT_CHANGED -> RISKY;
            case NULLABLE_ADDED -> request ? SAFE : BREAKING;
            case ENUM_VALUE_ADDED -> request ? SAFE : RISKY;
            case NULLABLE_REMOVED, ENUM_VALUE_REMOVED -> request ? BREAKING : SAFE;
            case CONSTRAINT_TIGHTENED -> request ? BREAKING : SAFE;
            case CONSTRAINT_LOOSENED -> request ? SAFE : RISKY;
            case PROPERTY_ADDED_REQUIRED -> request ? BREAKING : SAFE;
            case PROPERTY_REMOVED -> request ? RISKY : BREAKING;
            case PROPERTY_BECAME_REQUIRED -> request ? BREAKING : SAFE;
            case PROPERTY_BECAME_OPTIONAL -> request ? SAFE : BREAKING;
            case COMPOSITION_MEMBER_ADDED -> request ? SAFE : RISKY;
            case COMPOSITION_MEMBER_REMOVED -> request ? BREAKING : SAFE;
        };
    }

    @Override
    public String explain(RawChange c) {
        String what = label(c);
        String subj = c.subject();
        return switch (c.type()) {
            case PATH_REMOVED -> "Path " + q(c.path()) + " was removed";
            case PATH_ADDED -> "Path " + q(c.path()) + " was added";
            case OPERATION_REMOVED -> "Operation " + q(c.method() + " " + c.path()) + " was removed";
            case OPERATION_ADDED -> "Operation " + q(c.method() + " " + c.path()) + " was added";
            case OPERATION_DEPRECATED -> "Operation was marked deprecated";
            case OPERATION_UNDEPRECATED -> "Operation is no longer deprecated";
            case OPERATION_ID_CHANGED -> "operationId changed from " + q(c.oldValue()) + " to " + q(c.newValue())
                    + " (breaks generated clients)";
            case DOC_CHANGED -> "Operation " + subj + " changed";
            case PARAM_ADDED_REQUIRED -> "Required parameter " + q(c.fieldPath()) + " was added";
            case PARAM_ADDED_OPTIONAL -> "Optional parameter " + q(c.fieldPath()) + " was added";
            case PARAM_REMOVED -> "Parameter " + q(c.fieldPath()) + " was removed";
            case PARAM_BECAME_REQUIRED -> "Parameter " + q(c.fieldPath()) + " became required";
            case PARAM_BECAME_OPTIONAL -> "Parameter " + q(c.fieldPath()) + " became optional";
            case PARAM_LOCATION_CHANGED -> "Parameter " + q(c.fieldPath()) + " moved from " + q(c.oldValue())
                    + " to " + q(c.newValue());
            case REQUEST_BODY_ADDED -> "Optional request body was added";
            case REQUEST_BODY_ADDED_REQUIRED -> "Required request body was added";
            case REQUEST_BODY_REMOVED -> "Request body was removed";
            case REQUEST_BODY_BECAME_REQUIRED -> "Request body became required";
            case REQUEST_BODY_BECAME_OPTIONAL -> "Request body became optional";
            case MEDIA_TYPE_ADDED -> "Media type " + q(c.newValue()) + " was added";
            case MEDIA_TYPE_REMOVED -> "Media type " + q(c.oldValue()) + " was removed";
            case RESPONSE_STATUS_ADDED -> "Response status " + q(c.newValue()) + " was added";
            case RESPONSE_STATUS_REMOVED -> "Response status " + q(c.oldValue()) + " was removed";
            case RESPONSE_SUCCESS_STATUS_REMOVED -> "Success response status " + q(c.oldValue()) + " was removed";
            case TYPE_CHANGED -> what + " type changed from " + q(c.oldValue()) + " to " + q(c.newValue());
            case FORMAT_CHANGED -> what + " format changed from " + q(c.oldValue()) + " to " + q(c.newValue());
            case NULLABLE_ADDED -> what + " became nullable";
            case NULLABLE_REMOVED -> what + " is no longer nullable";
            case DEFAULT_CHANGED -> what + " default changed from " + q(c.oldValue()) + " to " + q(c.newValue());
            case ENUM_VALUE_ADDED -> what + " enum value " + q(c.newValue()) + " was added";
            case ENUM_VALUE_REMOVED -> what + " enum value " + q(c.oldValue()) + " was removed";
            case CONSTRAINT_TIGHTENED -> what + " constraint " + subj + " was tightened ("
                    + q(c.oldValue()) + " to " + q(c.newValue()) + ")";
            case CONSTRAINT_LOOSENED -> what + " constraint " + subj + " was loosened ("
                    + q(c.oldValue()) + " to " + q(c.newValue()) + ")";
            case PROPERTY_ADDED_REQUIRED -> what + " was added and is required";
            case PROPERTY_ADDED_OPTIONAL -> what + " was added";
            case PROPERTY_REMOVED -> what + " was removed";
            case PROPERTY_REMOVED_STRICT -> what + " was removed and extra properties are now rejected";
            case PROPERTY_BECAME_REQUIRED -> what + " became required";
            case PROPERTY_BECAME_OPTIONAL -> what + " became optional";
            case COMPOSITION_MEMBER_ADDED -> what + " " + subj + " member " + q(c.newValue()) + " was added";
            case COMPOSITION_MEMBER_REMOVED -> what + " " + subj + " member " + q(c.oldValue()) + " was removed";
            case SECURITY_REQUIREMENT_ADDED -> "Security requirement " + q(c.fieldPath()) + " was added";
            case SECURITY_REQUIREMENT_REMOVED -> "Security requirement " + q(c.fieldPath()) + " was removed";
            case SECURITY_SCOPE_ADDED -> "Scope " + q(c.newValue()) + " was added to security " + q(c.fieldPath());
        };
    }

    /** "Response field `a.b`", "Parameter `limit`", "Request body" ... */
    static String label(RawChange c) {
        String fp = c.fieldPath() == null ? "" : c.fieldPath();
        String loc = c.location() == null ? "" : c.location();
        if (loc.startsWith("parameter.")) {
            return "Parameter " + q(fp);
        }
        String side = loc.startsWith("request") ? "Request" : "Response";
        return fp.isEmpty() ? side + " body" : side + " field " + q(fp);
    }

    /** Backtick-quote a spec-controlled value; backticks inside are neutralised so output stays inert. */
    static String q(String value) {
        return "`" + String.valueOf(value).replace('`', '\'') + "`";
    }
}
