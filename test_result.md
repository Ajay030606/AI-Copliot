#====================================================================================================
# START - Testing Protocol - DO NOT EDIT OR REMOVE THIS SECTION
#====================================================================================================

# THIS SECTION CONTAINS CRITICAL TESTING INSTRUCTIONS FOR BOTH AGENTS
# BOTH MAIN_AGENT AND TESTING_AGENT MUST PRESERVE THIS ENTIRE BLOCK

# Communication Protocol:
# If the `testing_agent` is available, main agent should delegate all testing tasks to it.
#
# You have access to a file called `test_result.md`. This file contains the complete testing state
# and history, and is the primary means of communication between main and the testing agent.
#
# Main and testing agents must follow this exact format to maintain testing data. 
# The testing data must be entered in yaml format Below is the data structure:
# 
## user_problem_statement: {problem_statement}
## backend:
##   - task: "Task name"
##     implemented: true
##     working: true  # or false or "NA"
##     file: "file_path.py"
##     stuck_count: 0
##     priority: "high"  # or "medium" or "low"
##     needs_retesting: false
##     status_history:
##         -working: true  # or false or "NA"
##         -agent: "main"  # or "testing" or "user"
##         -comment: "Detailed comment about status"
##
## frontend:
##   - task: "Task name"
##     implemented: true
##     working: true  # or false or "NA"
##     file: "file_path.js"
##     stuck_count: 0
##     priority: "high"  # or "medium" or "low"
##     needs_retesting: false
##     status_history:
##         -working: true  # or false or "NA"
##         -agent: "main"  # or "testing" or "user"
##         -comment: "Detailed comment about status"
##
## metadata:
##   created_by: "main_agent"
##   version: "1.0"
##   test_sequence: 0
##   run_ui: false
##
## test_plan:
##   current_focus:
##     - "Task name 1"
##     - "Task name 2"
##   stuck_tasks:
##     - "Task name with persistent issues"
##   test_all: false
##   test_priority: "high_first"  # or "sequential" or "stuck_first"
##
## agent_communication:
##     -agent: "main"  # or "testing" or "user"
##     -message: "Communication message between agents"

# Protocol Guidelines for Main agent
#
# 1. Update Test Result File Before Testing:
#    - Main agent must always update the `test_result.md` file before calling the testing agent
#    - Add implementation details to the status_history
#    - Set `needs_retesting` to true for tasks that need testing
#    - Update the `test_plan` section to guide testing priorities
#    - Add a message to `agent_communication` explaining what you've done
#
# 2. Incorporate User Feedback:
#    - When a user provides feedback that something is or isn't working, add this information to the relevant task's status_history
#    - Update the working status based on user feedback
#    - If a user reports an issue with a task that was marked as working, increment the stuck_count
#    - Whenever user reports issue in the app, if we have testing agent and task_result.md file so find the appropriate task for that and append in status_history of that task to contain the user concern and problem as well 
#
# 3. Track Stuck Tasks:
#    - Monitor which tasks have high stuck_count values or where you are fixing same issue again and again, analyze that when you read task_result.md
#    - For persistent issues, use websearch tool to find solutions
#    - Pay special attention to tasks in the stuck_tasks list
#    - When you fix an issue with a stuck task, don't reset the stuck_count until the testing agent confirms it's working
#
# 4. Provide Context to Testing Agent:
#    - When calling the testing agent, provide clear instructions about:
#      - Which tasks need testing (reference the test_plan)
#      - Any authentication details or configuration needed
#      - Specific test scenarios to focus on
#      - Any known issues or edge cases to verify
#
# 5. Call the testing agent with specific instructions referring to test_result.md
#
# IMPORTANT: Main agent must ALWAYS update test_result.md BEFORE calling the testing agent, as it relies on this file to understand what to test next.

#====================================================================================================
# END - Testing Protocol - DO NOT EDIT OR REMOVE THIS SECTION
#====================================================================================================



#====================================================================================================
# Testing Data - Main Agent and testing sub agent both should log testing data below this section
#====================================================================================================
user_problem_statement: "Contributor 1 — AI editing commands + basic effects engine on the existing React/TS + Java Spring Boot + PostgreSQL video editor. Natural-language command -> AI (Claude Opus 5.5 / Sonnet 5.5 / GPT 6 Luna via Emergent proxy, rule-based fallback) -> structured JSON operations -> validation (dry run) -> proposed edit -> user approval -> timeline update -> DB save. Clip edits (trim start/end/range, split, merge, delete, duplicate, move, speed, reverse), effects (fire, smoke, glitch, glow, blur, B&W, brightness/contrast/saturation, opacity, remove), transitions (fade in/out, cross dissolve, glitch), text (add/change content/colour/size/position/duration), audio (add music, volume, mute original, fade in/out, remove). Undo/redo, persistence, follow-up commands. No FFmpeg export work."

backend:
  - task: "AI command proposal/approve/reject workflow + EditEngine operations"
    implemented: true
    working: true
    file: "backend/src/main/java/com/copilot/video/ai/{EditEngine,CommandInterpreter,RuleBasedParser,EditOperation,EditController}.java, command/CommandController.java"
    stuck_count: 0
    priority: "high"
    needs_retesting: true
    status_history:
        - working: true
          agent: "main"
          comment: "POST /api/projects/{id}/commands {text, selectedClipId?, model?} -> PROPOSED|NEEDS_CLARIFICATION|UNSUPPORTED|FAILED (timeline unchanged). POST .../commands/{cid}/approve applies as one undo step -> APPLIED; .../reject -> REJECTED. POST /api/projects/{id}/edits {operations:[...]} applies manual edits immediately. GET /api/ai/models. Smoke-tested with rules, claude-opus-5-5 and gpt-6-luna (tests/ai_edit_smoke.py)."

frontend:
  - task: "AI Copilot panel (model picker, proposal cards Apply/Discard, clarifications), effects library Add, Inspector controls, preview of effects/text/overlays/speed/volume"
    implemented: true
    working: true
    file: "frontend/src/components/editor/{AssistantPanel,EffectsPanel,Inspector,PreviewMonitor,Timeline,AudioBed,programLook}.tsx, pages/Editor.tsx"
    stuck_count: 0
    priority: "high"
    needs_retesting: true
    status_history:
        - working: true
          agent: "main"
          comment: "Screenshot verified: select clip -> 'Make this clip black and white and add a fade in' -> proposal -> Apply edit -> preview turns B&W, clip shows 'fx bw, fade in' badge."

test_plan:
  current_focus:
    - "AI command proposal/approve/reject workflow + EditEngine operations"
    - "AI Copilot panel (model picker, proposal cards Apply/Discard, clarifications), effects library Add, Inspector controls, preview of effects/text/overlays/speed/volume"
  test_all: false
  test_priority: "high_first"

agent_communication:
    - agent: "main"
      message: "Credentials in /app/memory/test_credentials.md (demo@copilot.dev / Demo!2345). Demo project 'Copilot demo' has sample.mp4 + sample2.mp4 on V1 and music.mp3 in the library."

# Step 4 + 5 (visual effects optimisation + FFmpeg export) — main agent notes
- Preview: cut detection by requestAnimationFrame + onEnded (playback now continues across clip ends / file ends / same-source splits), next clip preloaded, stream URLs resolved synchronously, gaps play through as black. Fire/smoke use a persistent pooled <video> per kind (480p preview variant via /api/assets/{fire|smoke}?variant=preview). Glitch is compositor-only (transform + opacity scanlines) with bursts. Memoized ClipBlock/AssistantPanel/MediaPanel.
- Export: RenderPlan renders trims/splits/order/gaps, speed (+atempo), clip volume, mute, fades, dissolve(dip), glitch (clip/V3/transition), B&W, blur, colour, fire+smoke (opacity/position), music fades. Not rendered: text, glow, reverse.
- tests/export_render_test.py: A/V sync PASS (max offset 15 ms) on trimmed+split+reordered+2x timeline; effects render frames verified.
- Export dialog: inline Preview player + Download, coverage note, shimmer progress.
