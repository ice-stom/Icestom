import { api } from './api.js';
import { byId, el, empty, replace, toast } from './dom.js';

const INPUT_TYPES = ['string', 'integer', 'number', 'bool', 'track'];

export function createBuildPane(ctx) {
    const nameInput = byId('build-name');
    const fileInput = byId('build-file');
    const stageList = byId('stage-list');
    const palette = byId('stage-palette');
    const preview = byId('build-preview');
    const sourcePanel = byId('build-source');
    const message = byId('build-message');
    const saveButton = byId('build-save');

    const inputsHost = ensureInputsHost();

    let draft = emptyDraft();
    let fileTouched = false;

    nameInput.addEventListener('input', () => {
        draft.name = nameInput.value;
        if (!fileTouched) fileInput.value = slug(draft.name);
    });

    fileInput.addEventListener('input', () => {
        fileTouched = true;
    });

    byId('build-reset').addEventListener('click', () => {
        draft = emptyDraft();
        fileTouched = false;
        nameInput.value = '';
        fileInput.value = '';
        preview.textContent = 'Nothing saved yet.';
        sourcePanel.open = false;
        setMessage('');
        render();
    });

    saveButton.addEventListener('click', save);

    function ensureInputsHost() {
        const existing = document.getElementById('build-inputs-panel');
        if (existing) return existing;

        const panel = el('section', {
            id: 'build-inputs-panel',
            class: 'card inputs-panel',
            style: 'margin-bottom:16px;overflow:visible',
        });
        stageList.parentElement?.insertBefore(panel, stageList);
        return panel;
    }

    function emptyDraft() {
        return {
            name: '',
            inputs: [],
            stages: [],
        };
    }

    function slug(value) {
        return value
            .toLowerCase()
            .replace(/[^a-z0-9]+/g, '-')
            .replace(/^-+|-+$/g, '')
            .slice(0, 48);
    }

    function varName(value) {
        const cleaned = String(value ?? '')
            .trim()
            .toLowerCase()
            .replace(/[^a-z0-9_]+/g, '_')
            .replace(/^_+|_+$/g, '')
            .slice(0, 32);
        return /^[a-z_]/.test(cleaned) ? cleaned : `v_${cleaned || 'input'}`;
    }


    function parseInputToken(value) {
        if (typeof value !== 'string') return null;
        const match = value.match(/^\{\{input\.([a-zA-Z0-9_]+)\}\}$/);
        return match ? match[1] : null;
    }

    function schemas() {
        return ctx.getBootstrap()?.stages ?? [];
    }

    function schemaFor(type) {
        return schemas().find((schema) => schema.type === type) ?? null;
    }

    function tracks() {
        return ctx.getBootstrap()?.tracks ?? [];
    }

    function setMessage(text, kind = '') {
        message.textContent = text;
        message.className = `message ${kind ? `is-${kind}` : ''}`;
    }

    function render() {
        renderInputsPanel();
        renderPalette();
        renderStages();
    }

    // --- Event inputs ---

    function renderInputsPanel() {
        const rows = draft.inputs.length === 0
            ? [empty('No event inputs yet. Add one to reuse a value across stages.')]
            : draft.inputs.map((inp, idx) => inputRow(inp, idx));

        replace(inputsHost, [
            el('div', { class: 'card-head', style: 'flex-wrap:wrap;gap:8px' }, [
                el('div', {}, [
                    el('h3', { class: 'card-title', text: 'Event Inputs' }),
                    el('p', { class: 'card-sub', text: 'Typed values become event inputs in the generated Lua file.' }),
                ]),
                el('div', { class: 'card-actions' }, [
                    el('button', { class: 'button button-small', text: '+ Integer', onClick: () => addInput('integer') }),
                    el('button', { class: 'button button-small', text: '+ Number', onClick: () => addInput('number') }),
                    el('button', { class: 'button button-small', text: '+ String', onClick: () => addInput('string') }),
                    el('button', { class: 'button button-small', text: '+ Boolean', onClick: () => addInput('bool') }),
                    el('button', { class: 'button button-small', text: '+ Track', onClick: () => addInput('track') }),
                ]),
            ]),
            el('div', {
                class: 'inputs-list',
                style: 'margin-top:12px;display:flex;flex-direction:column;gap:10px',
            }, rows),
        ]);
    }

    function addInput(type) {
        const base = type === 'track' ? 'track'
            : type === 'integer' ? 'count'
                : type === 'number' ? 'duration'
                    : type === 'bool' ? 'enabled' : 'label';
        const taken = new Set(draft.inputs.map((i) => i.name));
        let name = base;
        let n = 2;
        while (taken.has(name)) {
            name = `${base}_${n}`;
            n += 1;
        }

        const label = name.replaceAll('_', ' ').replace(/\b\w/g, (letter) => letter.toUpperCase());
        draft.inputs.push({ id: `in_${Date.now()}_${n}`, name, type, label, description: '' });
        render();
    }

    function inputRow(inp, idx) {
        const token = `{{input.${inp.name}}}`;

        return el('div', {
            class: 'input-row',
            style: 'display:flex;flex-wrap:wrap;align-items:flex-end;gap:10px;padding:10px;border-radius:8px;border:1px solid rgba(255,255,255,0.12)',
        }, [
            el('label', { class: 'field', style: 'flex:1 1 150px;min-width:140px' }, [
                el('span', { class: 'field-label', text: 'Name' }),
                el('input', {
                    type: 'text',
                    value: inp.name,
                    onChange: (e) => {
                        const oldName = inp.name;
                        const next = varName(e.currentTarget.value);
                        if (draft.inputs.some((other, otherIndex) => otherIndex !== idx && other.name === next)) {
                            e.currentTarget.value = oldName;
                            toast(`An input named ${next} already exists.`, 'error');
                            return;
                        }
                        inp.name = next;
                        renameInputReferences(oldName, next);
                        render();
                    },
                }),
            ]),
            el('label', { class: 'field', style: 'flex:0 1 130px;min-width:120px' }, [
                el('span', { class: 'field-label', text: 'Type' }),
                el('select', {
                    onChange: (e) => {
                        inp.type = INPUT_TYPES.includes(e.currentTarget.value) ? e.currentTarget.value : 'string';
                        render();
                    },
                }, INPUT_TYPES.map((t) => el('option', { value: t, selected: inp.type === t, text: t }))),
            ]),
            el('label', { class: 'field', style: 'flex:1 1 150px;min-width:140px' }, [
                el('span', { class: 'field-label', text: 'Label shown in game' }),
                el('input', {
                    type: 'text',
                    value: inp.label ?? inp.name,
                    onInput: (e) => { inp.label = e.currentTarget.value; },
                }),
            ]),
            el('label', { class: 'field', style: 'flex:1 1 190px;min-width:160px' }, [
                el('span', { class: 'field-label', text: 'Description' }),
                el('input', {
                    type: 'text',
                    value: inp.description ?? '',
                    onInput: (e) => { inp.description = e.currentTarget.value; },
                }),
            ]),
            el('div', { class: 'card-actions', style: 'flex:0 0 auto;align-items:center' }, [
                el('span', { class: 'player-chip', text: inp.type }),
                el('button', {
                    class: 'button button-small',
                    text: 'Copy var',
                    title: `Copy ${token}`,
                    onClick: () => {
                        navigator.clipboard?.writeText(token).catch(() => {});
                        toast(`Copied ${token}`);
                    },
                }),
                el('button', {
                    class: 'button button-danger button-small',
                    text: '×',
                    title: 'Remove input',
                    onClick: () => {
                        draft.inputs.splice(idx, 1);
                        render();
                    },
                }),
            ]),
        ]);
    }

    function renameInputReferences(oldName, newName) {
        if (!oldName || oldName === newName) return;
        const oldToken = `{{input.${oldName}}}`;
        const newToken = `{{input.${newName}}}`;

        for (const stage of draft.stages) {
            for (const [k, v] of Object.entries(stage.options ?? {})) {
                if (v === oldToken) stage.options[k] = newToken;
            }
        }
    }

    function matchingVariables(allowedTypes) {
        return draft.inputs.filter((inp) => allowedTypes.includes(inp.type));
    }

    function buildVariableOptgroup(allowedTypes) {
        const vars = matchingVariables(allowedTypes);
        if (vars.length === 0) return null;

        return el('optgroup', { label: 'Variables' }, vars.map((inp) =>
            el('option', {
                value: `{{input.${inp.name}}}`,
                text: `${inp.label || inp.name} (${inp.type})`,
            })
        ));
    }

    function trackDropdown(value, onChange, { allowVars = true } = {}) {
        const known = tracks();
        const varRef = parseInputToken(value);
        const options = known.includes(value) || !value || varRef ? known : [value, ...known];

        const children = [
            el('option', { value: '', text: known.length ? 'Choose a track' : 'No tracks loaded' }),
            ...options.map((t) => el('option', { value: t, text: t })),
        ];

        if (allowVars) {
            const group = buildVariableOptgroup(['track']);
            if (group) children.push(group);
        }

        const select = el('select', {
            style: 'width:100%',
            onChange: (e) => onChange(e.currentTarget.value),
        }, children);

        select.value = value ?? '';
        return select;
    }

    // --- Stage palette and stage list ---

    function renderPalette() {
        const available = schemas();
        if (available.length === 0) {
            replace(palette, el('span', { class: 'palette-label', text: 'This server has no stages the panel can configure.' }));
            return;
        }

        replace(palette, [
            el('span', { class: 'palette-label', text: 'Add a stage block:' }),
            ...available.map((schema) =>
                el('button', {
                    class: 'button button-small',
                    text: schema.label,
                    title: schema.description,
                    onClick: () => addStage(schema),
                })
            ),
        ]);
    }

    function renderStages() {
        if (draft.stages.length === 0) {
            replace(stageList, empty('No stages yet. Add one above to get started.'));
            return;
        }

        const items = [];
        draft.stages.forEach((stage, index) => {
            if (index > 0) {
                items.push(
                    el('div', { class: 'stage-separator', style: 'display:flex;align-items:center;gap:10px;margin:18px 0' }, [
                        el('hr', { style: 'flex:1;border:0;border-top:2px solid rgba(255,255,255,0.18)' }),
                        el('span', { class: 'field-hint', text: `Stage ${index + 1}` }),
                        el('hr', { style: 'flex:1;border:0;border-top:2px solid rgba(255,255,255,0.18)' }),
                    ])
                );
            }
            items.push(stageCard(stage, index));
        });

        replace(stageList, items);
    }

    function branchLabel(index) {
        let value = index;
        let label = '';
        do {
            label = String.fromCharCode(65 + value % 26) + label;
            value = Math.floor(value / 26) - 1;
        } while (value >= 0);
        return label;
    }

    function stageHeatMode(stage) {
        if (!Array.isArray(stage.splitBuckets)) stage.splitBuckets = [];
        return stage.heatMode ?? (stage.splitBuckets.length >= 2 ? 'parallel' : 'single');
    }

    function setStageHeatMode(stage, mode) {
        if (mode === 'single') {
            stage.heatMode = 'single';
            stage.splitBuckets = [];
        } else {
            if (!Array.isArray(stage.splitBuckets) || stage.splitBuckets.length < 2) stage.splitBuckets = [20, null];
            stage.heatMode = mode;
        }
        renderStages();
    }

    function stageActions(stage) {
        const mode = stageHeatMode(stage);

        return el('details', { class: 'stage-actions-dropdown' }, [
            el('summary', { class: 'button button-small', text: 'Options' }),
            el('div', { class: 'stage-actions-menu' }, [
                el('label', { class: 'stage-heat-option' }, [
                    el('input', {
                        type: 'checkbox',
                        checked: mode === 'parallel',
                        onChange: (e) => setStageHeatMode(stage, e.currentTarget.checked ? 'parallel' : (mode === 'parallel' ? 'single' : mode)),
                    }),
                    el('span', { text: 'Run multiple heats in parallel' }),
                ]),
                el('label', { class: 'stage-heat-option' }, [
                    el('input', {
                        type: 'checkbox',
                        checked: mode === 'sequential',
                        onChange: (e) => setStageHeatMode(stage, e.currentTarget.checked ? 'sequential' : (mode === 'sequential' ? 'single' : mode)),
                    }),
                    el('span', { text: 'Run multiple heats one after another' }),
                ]),
            ]),
        ]);
    }

    function stageSplitControls(stage) {
        if (!Array.isArray(stage.splitBuckets)) stage.splitBuckets = [];
        const mode = stageHeatMode(stage);
        const enabled = mode !== 'single' && stage.splitBuckets.length >= 2;
        if (!enabled) return null;

        return el('div', { class: 'split-box' }, [
            el('div', { class: 'split-options' }, [
                el('p', {
                    class: 'field-hint',
                    text: 'Each heat runs this stage with its own results. Parallel heats start together and share a spectator view; sequential heats run one after another. Set at most one heat to No limit (math.huge); otherwise finite limits must cover all entrants.',
                }),
                ...stage.splitBuckets.map((limit, bucketIndex) => el('div', { class: 'split-bucket' }, [
                    el('label', { class: 'field' }, [
                        el('span', { class: 'field-label', text: `Heat ${branchLabel(bucketIndex)} participant limit` }),
                        el('input', {
                            type: 'number',
                            min: 1,
                            value: limit ?? '',
                            placeholder: 'No limit',
                            onInput: (e) => {
                                const raw = e.currentTarget.value;
                                stage.splitBuckets[bucketIndex] = raw.trim() ? Math.max(1, Number(raw) || 1) : null;
                            },
                        }),
                    ]),
                    stage.splitBuckets.length > 2 ? el('button', {
                        class: 'button button-danger button-small',
                        text: 'Remove',
                        onClick: () => {
                            stage.splitBuckets.splice(bucketIndex, 1);
                            renderStages();
                        },
                    }) : null,
                ])),
                el('button', {
                    class: 'button button-small',
                    text: '+ Heat',
                    disabled: stage.splitBuckets.length >= 32,
                    onClick: () => {
                        if (stage.splitBuckets.length >= 32) return;
                        const unlimited = stage.splitBuckets.indexOf(null);
                        if (unlimited >= 0) stage.splitBuckets[unlimited] = 20;
                        stage.splitBuckets.push(null);
                        renderStages();
                    },
                }),
            ]),
        ]);
    }

    function stageCard(stage, index) {
        const schema = schemaFor(stage.type);
        if (!Array.isArray(stage.splitBuckets)) stage.splitBuckets = [];
        const mode = stageHeatMode(stage);
        const splitSummary = mode !== 'single'
            ? `${stage.splitBuckets.length} ${mode} heats`
            : 'Single stage';

        return el('div', {
            class: 'card stage-block-card',
            style: 'overflow:visible',
        }, [
            el('div', { class: 'card-head' }, [
                el('span', { class: 'stage-index', text: String(index + 1) }),
                el('div', {}, [
                    el('h3', { class: 'card-title', text: schema?.label ?? stage.type }),
                    el('p', { class: 'card-sub', text: `${stage.type} · ${splitSummary}` }),
                ]),
                el('div', { class: 'card-actions' }, [
                    stageActions(stage),
                    el('button', { class: 'button button-small', text: 'Up', disabled: index === 0, onClick: () => move(index, -1) }),
                    el('button', { class: 'button button-small', text: 'Down', disabled: index === draft.stages.length - 1, onClick: () => move(index, 1) }),
                    el('button', { class: 'button button-danger button-small', text: 'Remove', onClick: () => remove(index) }),
                ]),
            ]),

            el('div', { style: 'margin-top:12px' }, [
                el('label', { class: 'field' }, [
                    el('span', { class: 'field-label', text: 'Stage name' }),
                    el('input', {
                        type: 'text',
                        value: stage.name,
                        placeholder: schema?.label ?? 'Stage',
                        onInput: (e) => { stage.name = e.currentTarget.value; },
                    }),
                ]),

                stageSplitControls(stage),

                schema
                    ? el('div', { class: 'field-grid', style: 'margin-top:12px' }, schema.options.map((opt) => optionField(stage, opt)))
                    : el('p', { class: 'field-hint', text: 'This server no longer offers this stage type.' }),
            ]),
        ]);
    }

    function optionField(stage, option) {
        const value = stage.options[option.name];
        return el('label', { class: 'field' }, [
            el('span', { class: 'field-label', text: option.label + (option.required ? ' *' : '') }),
            optionInput(stage, option, value),
            option.description ? el('span', { class: 'field-hint', text: option.description }) : null,
        ]);
    }

    function optionInput(stage, option, value) {
        if (option.type === 'boolean') {
            const varGroup = buildVariableOptgroup(['bool']);
            if (varGroup) {
                const select = el('select', {
                    style: 'width:100%',
                    onChange: (e) => {
                        const raw = e.currentTarget.value;
                        stage.options[option.name] = parseInputToken(raw) ? raw : raw === 'true';
                    },
                }, [
                    el('option', { value: 'true', text: 'true' }),
                    el('option', { value: 'false', text: 'false' }),
                    varGroup,
                ]);
                select.value = parseInputToken(value) ? value : String(Boolean(value));
                return select;
            }

            return el('input', {
                type: 'checkbox',
                checked: Boolean(value),
                onChange: (e) => { stage.options[option.name] = e.currentTarget.checked; },
            });
        }

        if (option.type === 'number' || option.type === 'integer') {
            const varRef = parseInputToken(value);
            const numericVariables = matchingVariables(['number', 'integer']);
            const numberInput = el('input', {
                type: 'number',
                min: option.min,
                max: option.max,
                step: option.step ?? (option.type === 'integer' ? 1 : 'any'),
                value: varRef ? (stage.numberValues?.[option.name] ?? option.default ?? '') : (value ?? option.default ?? ''),
                disabled: Boolean(varRef),
                onInput: (e) => {
                    const input = e.currentTarget;
                    if (!input.value.trim()) {
                        stage.options[option.name] = option.default ?? null;
                    } else if (input.validity.valid) {
                        const number = Number(input.value);
                        stage.options[option.name] = number;
                        if (!stage.numberValues) stage.numberValues = {};
                        stage.numberValues[option.name] = number;
                    }
                },
            });

            if (numericVariables.length === 0) return numberInput;

            const selector = el('select', {
                style: 'width:100%',
                onChange: (e) => {
                    const raw = e.currentTarget.value;
                    if (raw === '__number') {
                        stage.options[option.name] = stage.numberValues?.[option.name] ?? option.default ?? null;
                    } else {
                        if (typeof stage.options[option.name] === 'number') {
                            if (!stage.numberValues) stage.numberValues = {};
                            stage.numberValues[option.name] = stage.options[option.name];
                        }
                        stage.options[option.name] = raw;
                    }
                    renderStages();
                },
            }, [
                el('option', { value: '__number', text: 'Enter a number' }),
                ...numericVariables.map((input) => el('option', {
                    value: `{{input.${input.name}}}`,
                    text: `${input.label || input.name} (${input.type})`,
                })),
            ]);
            selector.value = varRef ? value : '__number';
            return el('div', { class: 'number-option' }, [numberInput, selector]);
        }

        if (option.type === 'track' || option.choices) {
            if (option.type === 'track' && !option.choices) {
                return trackDropdown(value ?? option.default ?? '', (val) => {
                    stage.options[option.name] = val;
                });
            }

            const known = option.choices ?? [];
            const varRef = parseInputToken(value);
            const options = known.includes(value) || !value || varRef ? known : [value, ...known];

            const children = [
                el('option', { value: '', text: 'Choose one' }),
                ...options.map((choice) => el('option', { value: choice, text: choice })),
            ];
            const varGroup = buildVariableOptgroup(['string', 'track']);
            if (varGroup) children.push(varGroup);

            const select = el('select', {
                style: 'width:100%',
                onChange: (e) => { stage.options[option.name] = e.currentTarget.value; },
            }, children);

            select.value = value ?? option.default ?? '';
            return select;
        }

        const vars = matchingVariables(['string', 'track']);
        if (vars.length > 0) {
            const varGroup = buildVariableOptgroup(['string', 'track']);
            const select = el('select', {
                style: 'width:100%',
                onChange: (e) => {
                    stage.options[option.name] = e.currentTarget.value || (option.default ?? '');
                    renderStages();
                },
            }, [
                el('option', { value: '', text: `Literal: ${String(value ?? option.default ?? '')}` }),
                varGroup,
            ]);
            if (parseInputToken(value)) select.value = value;
            return el('div', { style: 'display:flex;flex-direction:column;gap:6px' }, [
                el('input', {
                    type: 'text',
                    value: value ?? option.default ?? '',
                    onInput: (e) => { stage.options[option.name] = e.currentTarget.value; },
                }),
                select,
            ]);
        }

        return el('input', {
            type: 'text',
            value: value ?? option.default ?? '',
            onInput: (e) => { stage.options[option.name] = e.currentTarget.value; },
        });
    }

    function addStage(schema) {
        const options = {};
        for (const option of schema.options) {
            if (option.default !== null && option.default !== undefined) options[option.name] = option.default;
        }

        draft.stages.push({
            type: schema.type,
            name: uniqueName(schema.label),
            splitBuckets: [],
            heatMode: 'single',
            options,
        });

        renderStages();
    }

    function uniqueName(base) {
        const taken = new Set(draft.stages.map((s) => s.name));
        if (!taken.has(base)) return base;
        let counter = 2;
        while (taken.has(`${base} ${counter}`)) counter += 1;
        return `${base} ${counter}`;
    }

    function move(index, delta) {
        const target = index + delta;
        if (target < 0 || target >= draft.stages.length) return;
        [draft.stages[index], draft.stages[target]] = [draft.stages[target], draft.stages[index]];
        renderStages();
    }

    function remove(index) {
        draft.stages.splice(index, 1);
        renderStages();
    }

    function documentStages() {
        return draft.stages.map((stage) => ({
            type: stage.type,
            name: stage.name.trim(),
            options: { ...(stage.options ?? {}) },
            split: Array.isArray(stage.splitBuckets) && stage.splitBuckets.length >= 2
                ? [...stage.splitBuckets]
                : null,
            heatMode: stageHeatMode(stage),
        }));
    }

    function stageEntryNames(stages) {
        return stages.flatMap((stage) => stage.split
            ? stage.split.map((_, index) => `${stage.name} ${branchLabel(index)}`)
            : [stage.name]);
    }

    function legacyStages(stage) {
        const heats = stage.heats;
        const base = {
            type: stage.type,
            name: stage.name,
            options: { ...(stage.options ?? {}) },
            splitBuckets: [],
            heatMode: 'single',
        };
        if (Array.isArray(stage.split) && stage.split.length >= 2) {
            return [{ ...base, splitBuckets: [...stage.split], heatMode: stage.heatMode ?? 'parallel' }];
        }
        if (!heats?.enabled) return [base];

        const count = Math.max(1, Math.min(32, Number(heats.count) || 1));
        const size = Math.max(1, Number(heats.playersPerHeat) || 1);

        if (heats.concurrent) {
            const branchCount = Math.max(2, count);
            return [{
                ...base,
                splitBuckets: Array.from({ length: branchCount }, () => size),
            }];
        }

        const template = heats.naming || '{{stage}} — Heat {{heat}}';
        return Array.from({ length: count }, (_, index) => {
            const heat = index + 1;
            const name = template
                .replaceAll('{{stage}}', stage.name)
                .replaceAll('{{heat}}', String(heat))
                .replaceAll('{{players}}', String(size));
            const options = { ...base.options };
            if (options.maxPlayers === undefined) options.maxPlayers = size;
            return { ...base, name, options };
        });
    }

    function inputFromDocument(input) {
        const name = input.name ?? input.key ?? 'input';
        const type = input.type === 'boolean' ? 'bool' : input.type;
        return {
            id: `in_${name}`,
            name,
            type: INPUT_TYPES.includes(type) ? type : 'string',
            label: input.label ?? name,
            description: input.description ?? '',
        };
    }

    async function save() {
        const file = fileInput.value.trim();

        if (!draft.name.trim()) return setMessage('Give the event a display name.', 'error');
        if (!file) return setMessage('Give the event a file name.', 'error');
        if (draft.stages.length === 0) return setMessage('An event needs at least one stage.', 'error');

        const stages = documentStages();
        if (stages.some((stage) => stage.split?.filter((limit) => limit === null).length > 1)) {
            return setMessage('Only one branch can have no participant limit (math.huge).', 'error');
        }
        const names = stageEntryNames(stages).map((name) => name.trim());
        if (names.some((n) => !n)) return setMessage('Every stage needs a name.', 'error');
        if (new Set(names).size !== names.length) {
            return setMessage('Stage names must be unique, including generated branch names.', 'error');
        }

        saveButton.disabled = true;
        setMessage('Saving…');

        try {
            const saved = await api.saveDefinition(file, {
                name: draft.name.trim(),
                inputs: draft.inputs.map((i) => ({
                    name: i.name,
                    type: i.type,
                    label: i.label?.trim() || i.name,
                    description: i.description?.trim() || '',
                })),
                stages,
            });

            preview.textContent = saved.source ?? 'The server did not return generated Lua.';
            sourcePanel.open = true;
            const stageCount = stages.reduce((count, stage) => count + (stage.split?.length ?? 1), 0);
            setMessage(`Saved as ${saved.name} (${stageCount} stage entries).`, 'good');
            await ctx.refreshBootstrap();
        } catch (error) {
            setMessage(error.message, 'error');
        } finally {
            saveButton.disabled = false;
        }
    }

    async function open(definition) {
        const spec = definition.document?.builderSpec;
        draft = spec
            ? {
                name: definition.document?.name ?? definition.title ?? '',
                inputs: (spec.inputs ?? []).map(inputFromDocument),
                stages: (spec.stages ?? []).flatMap(legacyStages),
            }
            : {
                name: definition.document?.name ?? definition.title ?? '',
                inputs: (definition.document?.inputs ?? []).map(inputFromDocument),
                stages: (definition.document?.stages ?? []).flatMap(legacyStages),
            };

        nameInput.value = draft.name;
        fileInput.value = definition.name;
        fileTouched = true;

        setMessage(`Editing ${definition.name}.`);
        render();

        try {
            const full = await api.readDefinition(definition.name);
            preview.textContent = full.source ?? 'Generated source is not available.';
            sourcePanel.open = true;
        } catch (error) {
            preview.textContent = 'Could not read the file from the server.';
            toast(error.message, 'error');
        }
    }

    return { render, open };
}
