// ==UserScript==
// @name         V12.4 MSN : trap reqs for banners
// @namespace    http://tampermonkey.net/
// @version      12.4
// @description  v12.3 + creative resolve ladder: defineSlot options -> creative comments -> structured Creative/Member fallback (fixes NA on native/Exchange ads, including Index Exchange bids whose creative_id is 0)
// @author       You
// @match        http://*/*
// @match        https://*/*
// @grant        none
// ==/UserScript==

(function () {
    'use strict';

    const communicationPrefix = "AffMsn_";
    const communicationObj = {
        userscript_injected: communicationPrefix + "userscript_injected",
        work_done_killme: communicationPrefix + "work_done_killme",
        maxReqReached_killme: communicationPrefix + "maxReqReached_killme",
        ad_status_board_updated: communicationPrefix + "ad_status_board_updated",
        aritical_link_found: communicationPrefix + "article_link_found"
    }

    const d1NetworkAdUnit = "42115163";
    const theirNetwork_One = "78792240"
    const theirNetwork_Two = "21804004266";

    const buyerMemberIds = [
        11122
    ]

    const keyOfExtraRows = [
        "extraRow_1"
    ]

    const adStatusBoardId = "adStatusBoard";
    const downloadBtnAffMnsId = "downloadBtnAffMns";
    const pidContainerAffMsnId = "pidContainerAffMsn";
    const sendSignalManualBtnAffMnsId = "sendSignalManualBtnAffMns"
    const clearBtnAffMnsId = "clearBtnAffMns";
    const allAdsMaxCountForHomePage = 10000000; // og 15 override coz we need to do manully testing
    const allAdsMaxCountForArticlePage = 10000000; // og 15 override coz we need to do manully testing
    let allAdsMaxCount = allAdsMaxCountForHomePage;
    let isHomePageChecked = false
    const affinityAdsMaxCount = 10000000; // og 3 override coz we need to do manully testing
    const arConAdsMaxCount = 10000000; // og 3 override coz we need to do manully testing


    var gatherAllReqState = false;
    // gatherAllReqState=true;
    var patternList = [
        "https://ib.adnxs.com/ut/v3",
        "https://ib.msn.com/ut/v3",
        "https://msft-ssp.adnxs.com/ut/v3",
        "https://irtb.msn.com/ut/v3",
        "https://rtb1-ib.msn.com/ut/v3",
        "https://rtb2-ib.msn.com/ut/v3",
        "https://exp-zks1-ib.msn.com/ut/v3"
    ];

    var reqIdentifierForWeblayout = "https://assets.msn.com/service/news/feed/pages/weblayout"
    var foundArticleLink = false

    var allAdsCount = 0;
    var affinityAdsCount = 0;
    var arConAdsCount = 0;
    var tagsCount = 0;
    var keepListening = true;


    //================================== local storage functions ==================================================
    function clearLocalStorage() {
        let localStorageKey = "__affMsnData";
        if (localStorage.getItem(localStorageKey)) {
            localStorage.removeItem(localStorageKey);
            if (document.getElementById(downloadBtnAffMnsId)) {
                document.getElementById(downloadBtnAffMnsId).style.display = "none";
            }
        }

        localStorageKey = "__affMsn_sri_Data";
        if (localStorage.getItem(localStorageKey)) {
            localStorage.removeItem(localStorageKey);
        }

        localStorageKey = "__affMnsLocation";
        if (localStorage.getItem(localStorageKey)) {
            localStorage.removeItem(localStorageKey);
        }
    }
    //================================== local storage functions ==================================================




    //================================== rawJsonData ==================================================

    const rawJsonData = {}


    //================================== Report generation functions ==================================================
    function init() {

        // debugger;
        // localStorage.setItem('__affMsnData', JSON.stringify(rawJsonData))
        // debugger;


        // comment this out for testing
        if (!localStorage.getItem('__affMsnData')) {
            alert('Unable to find v3 network request check in network tag if v3 requests are there...');
            return;
        }

        // debugger

        let __affMsnData = JSON.parse(localStorage.getItem('__affMsnData'));
        // uncomment this out for testing
        // __affMsnData = ""

        logger('complete __affMsnData : ', __affMsnData);
        let __affMsn_parsed_data = {};
        let error = {};
        let placements;
        let allUniqueNetworkAdunits = {};
        for (let key in __affMsnData) {
            __affMsn_parsed_data[key] = {};
            // debugger;
            __affMsnData[key].forEach(function (item, index) {
                if (item.d.payload) {
                    if (item.d && item.d.data && item.d.data.tags) {
                        let rawSummary = genRawSummary(item.d.data.tags);
                        if (rawSummary.errors.length) {
                            if (error[key]) {
                                error[key].push(...rawSummary.errors);
                            } else {
                                error[key] = [...rawSummary.errors]
                            }
                        }
                        if (rawSummary.result.length) {
                            rawSummary.result.forEach(function (rawSummaryItem, rawSummaryIndex) {
                                placements = getPlacementCode(item.d.payload, rawSummaryItem.uuid);
                                let placementCode = placements.code;

                                // debugger;
                                let allUniqueNetworkAdunits_temp = getAllUniqueNetworkAdunits(rawSummaryItem, [d1NetworkAdUnit, theirNetwork_One, theirNetwork_Two], allUniqueNetworkAdunits);
                                if (Object.entries(allUniqueNetworkAdunits_temp).length > 0) {

                                    for (const [key, value] of Object.entries(allUniqueNetworkAdunits_temp)) {
                                        if (allUniqueNetworkAdunits[key]) {
                                            if (value.cpm > allUniqueNetworkAdunits[key]['cpm']) {
                                                allUniqueNetworkAdunits[key] = value
                                            }
                                        } else {
                                            allUniqueNetworkAdunits[key] = value
                                        }
                                    }

                                }
                                // debugger;


                                if (placementCode !== "") {
                                    if (__affMsn_parsed_data[key][placementCode]) {
                                        __affMsn_parsed_data[key][placementCode].push(rawSummaryItem);
                                    }
                                    else {
                                        __affMsn_parsed_data[key][placementCode] = [rawSummaryItem];
                                    }

                                    if (__affMsn_parsed_data[key]["headers"]) {
                                        if (!__affMsn_parsed_data[key]["headers"][placementCode]) {
                                            __affMsn_parsed_data[key]["headers"][placementCode] = placements.sizes.map(obj => `${obj.width}x${obj.height}`).join(' | ') + ' : ' + placementCode;
                                        }
                                    }
                                    else {
                                        __affMsn_parsed_data[key]["headers"] = {
                                            [placementCode]: placements.sizes.map(obj => `${obj.width}x${obj.height}`).join(' | ') + ' : ' + placementCode,
                                        };
                                    }
                                }
                                else {
                                    let m = 'Unable to record data as placementCode not found for : '
                                    let rawSummaryInfo = getRawSummaryInfo(rawSummaryItem)
                                    let placementsErr = m + rawSummaryInfo
                                    if (error[key]) {
                                        error[key].push(placementsErr);
                                    } else {
                                        error[key] = [placementsErr]
                                    }
                                }
                            })
                        }
                    }
                }
                else {
                    if (item.d && item.d.data && item.d.data.tags) {
                        let rawSummary = genRawSummary(item.d.data.tags);
                        if (rawSummary.errors.length) {
                            if (error[key]) {
                                error[key].push(...rawSummary.errors);
                            } else {
                                error[key] = [...rawSummary.errors]
                            }
                        }
                        if (rawSummary.result.length) {
                            rawSummary.result.forEach(function (rawSummaryItem, rawSummaryIndex) {
                                let m = 'Unable to record data as placementCode not found for : '
                                let rawSummaryInfo = getRawSummaryInfo(rawSummaryItem)
                                let placementsErr = m + rawSummaryInfo
                                if (error[key]) {
                                    error[key].push(placementsErr);
                                } else {
                                    error[key] = [placementsErr]
                                }
                            })
                        }
                    } else {
                        let m = 'Payload is empty for this session also tags not found'
                        if (error[key]) {
                            error[key].push(m);
                        } else {
                            error[key] = [m]
                        }
                    }
                }
            });
        }


        // debugger
        // needUniqueNetworkAdunits will be true only for USA, so that in csv the additional rows will be added for unique network adunits
        let needUniqueNetworkAdunits = false;
        needUniqueNetworkAdunits = true;
        if (isUSA()) {
            needUniqueNetworkAdunits = true;
        }
        if (needUniqueNetworkAdunits) {
            if (Object.entries(allUniqueNetworkAdunits).length > 0) {
                __affMsn_parsed_data[keyOfExtraRows[0]] = allUniqueNetworkAdunits
            }
        }

        // debugger;
        if (Object.entries(__affMsn_parsed_data).length === 0) {
            alert('Issue in parsing __affMsn_parsed_data');
            return;
        }

        logger("summary :: ", __affMsn_parsed_data);
        formateCsvData(__affMsn_parsed_data, error);
    }



    function getPlacementCode(payload, uuid) {
        let placementsCS = {
            code: "",
            sizes: []
        };
        if (payload.tags && Array.isArray(payload.tags) && payload.tags.length > 0) {
            let temp_payload = "";
            for (let i = 0; i < payload.tags.length; i++) {
                if (payload.tags[i].uuid && payload.tags[i].uuid === uuid) {
                    temp_payload = payload.tags[i]
                    break
                }
            }
            if (temp_payload !== "") {
                placementsCS.code = temp_payload.code;
                if (temp_payload.primary_size && Array.isArray(temp_payload.primary_size)) {
                    placementsCS.sizes = placementsCS.sizes.concat(temp_payload.primary_size);
                }
                if (temp_payload.sizes && Array.isArray(temp_payload.sizes)) {
                    placementsCS.sizes = placementsCS.sizes.concat(temp_payload.sizes);
                }
            }
        }
        return placementsCS;
    }



    // let debugOddEven = 0;
    function genRawSummary(tags) {
        let er = [];
        let res = [];
        if (Array.isArray(tags)) {
            tags.forEach(function (item, index) {
                let re = {
                    "uuid": "",
                    "creative": ["NA"],
                    "width": "NA",
                    "height": "NA",
                    "cpm": "NA",
                    "errors": []
                };
                let temp_tags = item;
                if (temp_tags.ads) {

                    if (Array.isArray(temp_tags.ads)) {

                        if (temp_tags.uuid) {
                            re["uuid"] = temp_tags.uuid

                            let temp_ads = temp_tags.ads[0];

                            // ~~ CPM
                            if (temp_ads.cpm) {
                                re["cpm"] = temp_ads.cpm;
                            }

                            if (temp_ads.rtb) {
                                if (temp_ads.rtb.banner) {

                                    // ~~ WITDH
                                    if (temp_ads.rtb.banner.width) {
                                        re["width"] = temp_ads.rtb.banner.width;
                                    }
                                    else {
                                        re['errors'].push('width missing');
                                    }

                                    // ~~ HEIGHT
                                    if (temp_ads.rtb.banner.height) {
                                        re["height"] = temp_ads.rtb.banner.height;
                                    }
                                    else {
                                        re['errors'].push('height missing');
                                    }

                                    // ~~ CONTENT
                                    if (temp_ads.rtb.banner.content) {
                                        let parsedContent = parseContent(temp_ads.rtb.banner.content);

                                        // Ladder: ad-unit path -> creative comments -> structured bid fields
                                        if (parsedContent.adunit.length > 0) {
                                            re["creative"] = parsedContent.adunit;
                                        }
                                        else if (parsedContent.adunit_f.length > 0) {
                                            re["creative"] = parsedContent.adunit_f;
                                        }
                                        else {
                                            let structuredCreative = buildCreativeLabelFromAd(temp_ads);
                                            if (structuredCreative) {
                                                re["creative"] = [structuredCreative];
                                            }
                                        }
                                    }
                                    else {
                                        re['errors'].push('Content missing in tags->ads->rtb...');
                                        let structuredCreative = buildCreativeLabelFromAd(temp_ads);
                                        if (structuredCreative) {
                                            re["creative"] = [structuredCreative];
                                        }
                                    }
                                }
                                else {
                                    re['errors'].push('banner is missing in tags->ads->');
                                }
                            }
                            else {
                                re['errors'].push('rtb is missing in tags->ads');
                            }
                            res.push(re)
                        }
                        else {
                            let tagErr = genErrWhenTagHasIssue(temp_tags, 'tags->uuid is missing')
                            er.push(tagErr)
                        }
                    }
                    else {
                        let tagErr = genErrWhenTagHasIssue(temp_tags, 'tags->ads is not an array')
                        er.push(tagErr)
                    }
                }
                else {
                    let tagErr = genErrWhenTagHasIssue(temp_tags, 'tags obj doesnt have ads obj')
                    er.push(tagErr)
                }
            });
        }
        else {
            let tagErr = genErrWhenTagHasIssue({}, 'tags obj is not a array form the response')
            er.push(tagErr)
        }

        return {
            "result": res,
            "errors": er
        };
    }

    //================================== Report generation functions ==================================================


    //================================== Error handling functions ==================================================


    function getRawSummaryInfo(rawSummary) {
        let ret = ""
        if (rawSummary.creative && rawSummary.creative.length) {
            ret += " - creative : " + rawSummary.creative.join('-')
        }
        if (rawSummary.cpm) {
            ret += " - cpm : " + rawSummary.cpm
        }
        if (rawSummary.width) {
            ret += " - width : " + rawSummary.width
        }
        if (rawSummary.height) {
            ret += " - height : " + rawSummary.height
        }
        if (rawSummary.errors && rawSummary.errors.length) {
            ret += " - errors : " + rawSummary.errors.join(',')
        }
        if (rawSummary.uuid) {
            ret += " - uuid : " + rawSummary.uuid
        }
        return ret.replaceAll(',', '-')
    }


    function genErrWhenTagHasIssue(tag, msg) {
        let tagIdentifier = getTagIdentifier(tag)
        let tempEr = tagIdentifier + " : " + msg
        return tempEr
    }


    function getTagIdentifier(tag) {
        if (tag.auction_id) {
            return "auction_id : " + tag.auction_id
        }
        else if (tag.uuid) {
            return "uuid : " + tag.uuid
        }
        else if (tag.tag_id) {
            return "tag_id : " + tag.tag_id
        }
        else if (tag.ad_profile_id) {
            return "ad_profile_id : " + tag.ad_profile_id
        }
        else {
            return "TagIdentifier_Not_found"
        }
    }

    //================================== Error handling functions ==================================================


    //================================== Netwrok Req Cap functions ==================================================

    function overRideXhr() {

        let open = window.XMLHttpRequest.prototype.open,
            send = window.XMLHttpRequest.prototype.send;

        function openReplacement(method, url, async, user, password) {
            this._url = url;
            if (gatherAllReqState) {
                let sData = {
                    'type': 'aff_network_obj',
                    'e': 'xhr_open',
                    'd': url
                };
                validateAndSendReq(url, sData);
            }

            return open.apply(this, arguments);
        }

        function sendReplacement(data) {
            this._data = data;
            if (gatherAllReqState) {
                let sData = {
                    'type': 'aff_network_obj',
                    'e': 'xhr_send',
                    'd': {
                        'url': this._url,
                        'data': data
                    }
                };
                validateAndSendReq(this._url, sData);
            }

            if (this.onreadystatechange) {
                this._onreadystatechange = this.onreadystatechange;
            }

            this.onreadystatechange = onReadyStateChangeReplacement;
            return send.apply(this, arguments);
        }

        function onReadyStateChangeReplacement() {

            if (!keepListening) {
                return;
            }


            if (this.onreadystatechange && this.readyState
                && this.readyState === 4 && (this.responseType === '' || this.responseType == 'text')) {
                validateAndSendReq(this._url, {
                    'type': 'aff_network_obj',
                    'e': 'xhr_ready',
                    'd': {
                        'url': this._url,
                        'data': this.responseText ? this.responseText : 'NA',
                        'payload': this._data
                    }
                });

                try {
                    if (this._url.includes(patternList[0])) {
                        let updatedResponseText = validateAndUpdateResponseText(this.responseText, this._data);
                        if (updatedResponseText !== "") {
                            Object.defineProperties(this, {
                                responseText: {
                                    value: JSON.stringify(updatedResponseText),
                                    writable: true,
                                },
                            });
                        }
                    }
                }
                catch (e) { }
            }

            if (this._onreadystatechange) {
                return this._onreadystatechange.apply(this, arguments);
            }


        }

        window.XMLHttpRequest.prototype.open = openReplacement;
        window.XMLHttpRequest.prototype.send = sendReplacement;
    }


    function overRideFetch() {
        const originalFetch = window.fetch;

        window.fetch = async function (url, options) {
            try {
                const response = await originalFetch(url, options);
                const responseClone = response.clone();
                const responseData = await responseClone.text();

                handleFilterFromFetchReq(url, responseData, options);

                return response;
            } catch (error) {
                console.error("Fetch Error:", error);
                throw error;
            }
        };
    }


    function handleFilterFromFetchReq(url, responseData, options) {
        if (!foundArticleLink) {
            if (url && url.includes(reqIdentifierForWeblayout)) {
                console.log("First weblayout req found");
                let parsed = safelyParseJSON(responseData);
                if (parsed !== "") {
                    if (parsed.sections && Array.isArray(parsed.sections) && parsed.sections.length > 0) {
                        let firstArticle = getFirstArticle(parsed.sections);
                        if (firstArticle && firstArticle.url) {
                            foundArticleLink = true
                            console.log("First article URL found: ", firstArticle.url);
                            logger(communicationObj.aritical_link_found, firstArticle.url);
                        }
                    }
                    console.log("weblayout req parsed data : ", parsed);
                }
                else {
                    console.log("weblayout req parsing issue");
                }
            }
        }
    }


    function getFirstArticle(sections) {
        for (const section of sections) {
            if (section.region && section.region === "cardData") {
                if (section.cards && Array.isArray(section.cards) && section.cards.length > 0) {
                    for (const card of section.cards) {
                        if (card.type === "article") {
                            return card;
                        }
                    }
                }
            }
        }
        return null;
    }


    function listenOnTopLevelMessage() {
        window.addEventListener('message', function (event) {
            if (event.data) {
                handleReqUpdate(event.data);
            }
        });
    }


    function handleReqUpdate(data) {
        if (data.type && data.type === "aff_network_obj") {

            updateCurrentLocation();

            if (data.d && data.d.data) {
                let parsed = safelyParseJSON(data.d.data);
                if (parsed !== "") {
                    data.d.data = parsed;
                }

                parsed = "";
                parsed = safelyParseJSON(data.d.payload);
                if (parsed !== "") {
                    data.d.payload = parsed;
                }
                else {
                    data.d.payload = "";
                }
            }

            let sessionId = getSesstionId();
            let localStorageKey = '__affMsnData';
            if (!localStorage.getItem(localStorageKey)) {
                localStorage.setItem(localStorageKey, JSON.stringify({ [sessionId]: [data] }));
                checkIfAffOrArkonHasCame("1", data)
            }
            else {
                let __dd = JSON.parse(localStorage.getItem(localStorageKey));
                if (__dd.hasOwnProperty(sessionId)) {
                    __dd[sessionId].push(data);
                }
                else {
                    __dd[sessionId] = [data];
                }
                localStorage.setItem(localStorageKey, JSON.stringify(__dd));
                checkIfAffOrArkonHasCame("2", data)
            }

            logger("requpdate : ", localStorageKey, JSON.parse(localStorage.getItem(localStorageKey)));
        }

        if (data.type && data.type === "aff_sri") {

            let sessionId = getSesstionId();
            let localStorageKey = '__affMsn_sri_Data';
            let location = "";
            let updateDataFlag = false;
            let sData;
            let __dd;
            let code = data.code;
            let newData = {};
            if (code && data.l && data.t) {
                if (!localStorage.getItem(localStorageKey)) {
                    location = getElementLocation(data.t, data.l);
                    if (location !== "") {
                        data["location"] = location;
                        newData[[sessionId]] = {};
                        newData[sessionId][[code]] = data;
                        updateDataFlag = true;
                        sData = newData;
                    }
                }
                else {
                    __dd = JSON.parse(localStorage.getItem(localStorageKey));
                    if (!__dd.hasOwnProperty(sessionId)) {
                        location = getElementLocation(data.t, data.l);
                        if (location !== "") {
                            data["location"] = location;
                            __dd[[sessionId]] = {};
                            __dd[sessionId][[code]] = data;
                            updateDataFlag = true;
                            sData = __dd;
                        }
                    }
                    else {
                        let sessionData = __dd[sessionId];
                        if (!sessionData[code]) {
                            location = getElementLocation(data.t, data.l);
                            if (location !== "") {
                                data["location"] = location;
                                __dd[sessionId][[code]] = data;
                                updateDataFlag = true;
                                sData = __dd;
                            }
                        }
                    }

                }

                if (updateDataFlag) {
                    localStorage.setItem(localStorageKey, JSON.stringify(sData));
                    checkIfAffOrArkonHasCame("3", sData)
                    logger("requpdate : ", localStorageKey, JSON.parse(localStorage.getItem(localStorageKey)));
                }
            }

        }
    }


    function sendMsgAtTopLevel(data) {
        logger('sending : ', data);
        window.top.postMessage(data, '*');
    }


    function validateAndSendReq(url, data) {
        patternList.forEach(function (item, index) {
            if (url && url.includes(item)) {
                sendMsgAtTopLevel(data);
            }
        });
    }

    function validateAndUpdateResponseText(responseText, payloadData) {
        let re = "";
        let parsed = "";
        parsed = safelyParseJSON(responseText);
        if (parsed === "") {
            return re;
        }

        let s = parsed;

        if (Array.isArray(s.tags)
            && s.tags[0].ads
            && Array.isArray(s.tags[0].ads)
            && s.tags[0].ads[0].rtb
            && s.tags[0].ads[0].rtb.banner
            && s.tags[0].ads[0].rtb.banner.content) {

            var oPayload = JSON.parse(payloadData);
            var code = oPayload.tags[0].code;

            let k = s.tags[0].ads[0].rtb.banner.content + '\x3Cscript>try{var r = frameElement.getBoundingClientRect();var d = { type:`aff_sri`, l:r.left, t:r.top, w:r.width, h:r.height, code:"' + code + '" }; top.postMessage(d,"*");}catch(e3344){}\x3C/script>';

            s.tags[0].ads[0].rtb.banner.content = k;

            re = s;
        }
        return re;
    }


    function manulTriggerSendSignalToNodeJS() {
        clickBtnById(downloadBtnAffMnsId);
        clickBtnById(clearBtnAffMnsId);
        setTimeout(function () {
            sendSignalToNodeJS(communicationObj.maxReqReached_killme, {
                allAdsCount: allAdsCount,
                affinityAdsCount: affinityAdsCount,
                arConAdsCount: arConAdsCount
            });
        }, 1500);
    }


    function sendSignalToNodeJS(signalType, data = {}) {
        console.log(signalType);
        console.log(JSON.stringify(data));
    }


    //================================== Netwrok Req Cap functions ==================================================



    //================================== CSV functions ==================================================

    function formateCsvData(__affMsn_parsed_data, error) {
        let csvObjs = genCsvObjs(__affMsn_parsed_data);
        let csvRows = [];

        let e = [" "];
        let p = __affMsn_parsed_data;
        for (let sessionKey in p) {
            let updateLSUrl = updateLS_Url(sessionKey);
            if (updateLSUrl !== "") {
                csvRows = csvRows.concat(["url : " + updateLSUrl]);
            }


            let extraRows = []
            if (ignoreCsvRowUpdated(sessionKey)) {
                let extraRows_temp_1 = clubAllUniqueOurNetWorkAdunits(p[sessionKey])
                if (extraRows_temp_1.length > 0) {
                    extraRows = extraRows.concat(extraRows_temp_1)
                }
            } else {
                let temp_csvObjs = updateCsvData(p[sessionKey], csvObjs[sessionKey], sessionKey);

                if (error[sessionKey]) {
                    temp_csvObjs["Common_error"] = ["Common_error"]
                    error[sessionKey].forEach(function (err, errIndex) {
                        let m = err.replace(",", "-")
                        temp_csvObjs["Common_error"].push(m)
                    })
                }

                csvRows = csvRows.concat(convertCsvRow(temp_csvObjs));
            }


            if (extraRows.length > 0) {
                csvRows = csvRows.concat(extraRows);
            }
            csvRows = csvRows.concat(e);
        }
        if (error.length > 0) {
            csvRows.push("CommonErrors : ")
            csvRows.push(error.toString())
        }
        genCsv(csvRows, "report", "csv");
    }

    function updateLS_Url(sessionKey) {
        let re = "";
        let localStorageKey = "__affMnsLocation";
        if (localStorage.getItem(localStorageKey)) {
            let __dd = JSON.parse(localStorage.getItem(localStorageKey));
            if (__dd.hasOwnProperty(sessionKey)) {
                re = __dd[sessionKey];
            }
        }
        return re;
    }

    function updateCsvData(sessionData, csvObj, sessionKey) {
        let sessionCheck = 0;
        for (let in_sessionKey in sessionData) {
            if (in_sessionKey !== "headers") {
                sessionCheck++;
                sessionData[in_sessionKey].forEach(function (item, index) {
                    if (sessionCheck === 1) {
                        csvObj['session_' + sessionKey].push(getReadableDateTime(sessionKey));
                    }
                    csvObj['creative_' + sessionKey + "_" + in_sessionKey].push(item.creative.join(' & ').replace(/,/g, ' ').replace(/"/g, ''));
                    csvObj['cpm_' + sessionKey + "_" + in_sessionKey].push(item.cpm);
                    csvObj['fill_' + sessionKey + "_" + in_sessionKey].push(item.width + "x" + item.height);
                    csvObj['error_' + sessionKey + "_" + in_sessionKey].push(item.errors.join(' & ').replace(/,/g, ' '));
                    csvObj['space_' + sessionKey + "_" + in_sessionKey].push("");
                });
            }
        }
        return csvObj;
    }


    function convertCsvRow(data) {
        const maxLength = Math.max(...Object.values(data).map(column => column.length));
        const csvRows = [];
        for (let i = 0; i < maxLength; i++) {
            const row = Object.values(data).map(column => column[i] || "").join(",");
            csvRows.push(row);
        }
        return csvRows;
    }


    function genCsv(csvRows, fileName, extension) {
        const csvOutput = csvRows.join("\n");
        const blob = new Blob([csvOutput], { type: "text/csv;charset=utf-8" });
        const link = document.createElement("a");
        link.href = URL.createObjectURL(blob);
        link.download = genFileName(fileName, extension);
        document.body.appendChild(link);
        link.click();
        document.body.removeChild(link);
        downloadJsonFileOfCurrentData(fileName)
    }


    function downloadJsonFileOfCurrentData(fileName) {
        let __affMsnData = JSON.parse(localStorage.getItem('__affMsnData'));
        const jsonOutput = JSON.stringify(__affMsnData, null, 2);
        const jsonBlob = new Blob([jsonOutput], { type: "application/json;charset=utf-8" });
        const jsonLink = document.createElement("a");
        jsonLink.href = URL.createObjectURL(jsonBlob);
        jsonLink.download = genFileName(fileName, "json");
        document.body.appendChild(jsonLink);
        jsonLink.click();
        document.body.removeChild(jsonLink);
    }


    function genCsvObjs(__affMsn_parsed_data) {
        let csvObj = {};
        let p = __affMsn_parsed_data;
        for (let sessionKey in p) {
            csvObj[sessionKey] = {};
            if (ignoreCsvRowUpdated(sessionKey)) {
                csvObj[sessionKey] = p[sessionKey]
            } else {
                for (let in_sessionKey in p[sessionKey]) {
                    if (in_sessionKey === "headers") {
                        for (let headerKey in p[sessionKey][in_sessionKey]) {
                            csvObj[sessionKey]['session_' + sessionKey] = [
                                "Session"
                            ];

                            let f_creativeHeader = p[sessionKey][in_sessionKey][headerKey];
                            let l_creativeHeader = mapCreativerHeader(sessionKey, headerKey);
                            if (l_creativeHeader !== "") {
                                f_creativeHeader = f_creativeHeader + ' | ' + l_creativeHeader;
                            }
                            csvObj[sessionKey]['creative_' + sessionKey + "_" + headerKey] = [
                                f_creativeHeader
                            ];

                            csvObj[sessionKey]['cpm_' + sessionKey + "_" + headerKey] = [
                                "Cpm"
                            ];
                            csvObj[sessionKey]['fill_' + sessionKey + "_" + headerKey] = [
                                "Fill size"
                            ];
                            csvObj[sessionKey]['error_' + sessionKey + "_" + headerKey] = [
                                "Error"
                            ];
                            csvObj[sessionKey]['space_' + sessionKey + "_" + headerKey] = [
                                ""
                            ];
                        }
                    }
                }
            }
        }
        return csvObj;
    }

    function mapCreativerHeader(sessionKey, headerKey) {
        let location = "";
        if (localStorage.getItem('__affMsn_sri_Data')) {
            let parsed = safelyParseJSON(localStorage.getItem('__affMsn_sri_Data'));
            if (parsed !== "" && parsed[sessionKey] && parsed[sessionKey][headerKey]
                && parsed[sessionKey][headerKey]["location"]) {
                location = parsed[sessionKey][headerKey]["location"];
            }
        }
        return location;
    }

    //================================== CSV functions ==================================================


    //================================== Utility functions ==================================================

    // creative + cpm as two CSV columns (commas/quotes inside creative flattened so they don't break columns)
    function formatCreativeCpmCsv(item) {
        let creative = (item.creative || []).join(' & ').replace(/,/g, ' ').replace(/"/g, '');
        return creative + "," + item.cpm;
    }


    function clubAllUniqueOurNetWorkAdunits(sessionObj) {
        let extraRows = []
        let objAsPerSize = {}
        let affObjAsPerSize = {}

        for (const [key, value] of Object.entries(sessionObj)) {
            let newKey = value.width + "x" + value.height

            if (objAsPerSize[newKey]) {
                if (value.creative) {
                    value.creative.forEach(function (crev) {
                        if (!crev.includes(d1NetworkAdUnit)) {
                            objAsPerSize[newKey].push(value)
                        }
                    })
                } else {
                    objAsPerSize[newKey].push(value)
                }
            } else {
                if (value.creative) {
                    value.creative.forEach(function (crev) {
                        if (!crev.includes(d1NetworkAdUnit)) {
                            objAsPerSize[newKey] = [value]
                        }
                    })
                } else {
                    objAsPerSize[newKey] = [value]
                }
            }


            if (affObjAsPerSize[newKey]) {
                if (value.creative) {
                    value.creative.forEach(function (crev) {
                        if (crev.includes(d1NetworkAdUnit)) {
                            affObjAsPerSize[newKey].push(value)
                        }
                    })
                } else {
                    affObjAsPerSize[newKey].push(value)
                }
            } else {
                if (value.creative) {
                    value.creative.forEach(function (crev) {
                        if (crev.includes(d1NetworkAdUnit)) {
                            affObjAsPerSize[newKey] = [value]
                        }
                    })
                } else {
                    affObjAsPerSize[newKey] = [value]
                }
            }
        }

        for (const [key, value] of Object.entries(objAsPerSize)) {
            extraRows.push('')
            extraRows.push(key)
            if (value.length > 0) {
                value.forEach(function (val) {
                    extraRows.push(formatCreativeCpmCsv(val))
                })
            }
            if (affObjAsPerSize[key]) {
                affObjAsPerSize[key].forEach(function (affObjAdSize) {
                    // Our network on its own row in cols 3-4 (keeps CSV readable in Sheets)
                    extraRows.push("-------,-------," + formatCreativeCpmCsv(affObjAdSize));
                })
                delete affObjAsPerSize[key];
            }
        }

        if (Object.entries(affObjAsPerSize).length > 0) {
            for (const [key, value] of Object.entries(affObjAsPerSize)) {
                extraRows.push('')
                extraRows.push(key)
                if (value.length > 0) {
                    value.forEach(function (val) {
                        extraRows.push("-------,-------," + formatCreativeCpmCsv(val))
                    })
                }
            }
        }
        return extraRows;
    }


    function ignoreCsvRowUpdated(val) {
        return keyOfExtraRows.indexOf(val) > -1 ? true : false
    }


    function getAllUniqueNetworkAdunits(rawSummaryItem, networkCodes) {
        let creatives = {};
        if (rawSummaryItem.creative && rawSummaryItem.cpm && rawSummaryItem.width && rawSummaryItem.height) {
            rawSummaryItem.creative.forEach(function (item, index) {
                networkCodes.forEach(function (networkCode, networkCodeIndex) {
                    if (item.includes(networkCode)) {
                        let updatedCreative = false;
                        if (creatives[item]) {
                            if (creatives[item]["cpm"] < rawSummaryItem.cpm) {
                                updatedCreative = true
                            }
                        } else {
                            updatedCreative = true
                        }

                        if (updatedCreative) {
                            creatives[item] = {
                                creative: rawSummaryItem.creative,
                                cpm: rawSummaryItem.cpm,
                                width: rawSummaryItem.width,
                                height: rawSummaryItem.height
                            }
                        }
                    }
                })

            });
        }

        return creatives;
    }

    function splitFromSecondOccurrence(inputString, character) {
        const firstIndex = inputString.indexOf(character);

        if (firstIndex === -1 || inputString.indexOf(character, firstIndex + 1) === -1) {
            return [inputString];
        }

        const secondIndex = inputString.indexOf(character, firstIndex + 1);

        const result = [
            inputString.slice(0, secondIndex),
            inputString.slice(secondIndex + 1)
        ];

        return result;
    }


    function getElementLocation(top, left) {
        let location = "";

        var viewportWidth = window.innerWidth || document.documentElement.clientWidth || document.body.clientWidth;
        var viewportHeight = window.innerHeight || document.documentElement.clientHeight || document.body.clientHeight;
        var horizontalMidPoint = viewportWidth / 2;
        var verticalMidPoint = viewportHeight / 2;

        if (left > horizontalMidPoint) {
            location = "SIDE";
            if ((top + window.scrollY) < verticalMidPoint) {
                location = "ATF " + location;
            }
            else if ((top + window.scrollY) > verticalMidPoint) {
                location = "BTF " + location;
            }
        }
        else if ((top + window.scrollY) < verticalMidPoint) {
            location = "ATF";
        }
        else if ((top + window.scrollY) > verticalMidPoint) {
            location = "BTF";
        }
        return location;
    }

    function getSesstionId() {
        let re = "";;
        if (!window.__affMsnSession) {
            window.__affMsnSession = new Date().getTime();
        }
        re = window.__affMsnSession;
        return re;
    }

    function logger(msg1 = "-", msg2 = "-", msg3 = "-") {
        let tag = "affMsn : ";
        console.log(tag, msg1, msg2, msg3);
    }

    function safelyParseJSON(json) {
        var parsed = "";
        try {
            parsed = JSON.parse(json);
        } catch (e) { }
        return parsed;
    }

    function triggerInit() {
        if (window == window.top && !window.__aff_network_obj_status) {
            window.__aff_network_obj_status = true;
            createUiElements();
        }
    }

    function createUiElements() {
        const Z = "1000000000";

        // ── control bar (always visible) ──────────────────────────────────
        let bar = document.createElement('div');
        bar.style.cssText = [
            'position:fixed', 'top:0', 'left:0', 'z-index:' + Z,
            'display:flex', 'flex-direction:row', 'gap:4px',
            'padding:4px 6px', 'background:#111', 'border-radius:0 0 8px 0',
            'box-shadow:0 2px 8px rgba(0,0,0,0.5)'
        ].join(';');
        document.body.appendChild(bar);

        function makeToggleBtn(label, targetId, getTargetEl) {
            let btn = document.createElement('button');
            btn.textContent = label;
            btn.style.cssText = [
                'padding:4px 8px', 'font-size:11px', 'font-weight:bold',
                'cursor:pointer', 'border:1px solid #555', 'border-radius:4px',
                'background:#333', 'color:#aaa', 'transition:background 0.15s,color 0.15s'
            ].join(';');
            btn.addEventListener('click', function () {
                let el = getTargetEl ? getTargetEl() : document.getElementById(targetId);
                if (!el) return;
                let isHidden = el.style.display === 'none' || el.style.display === '';
                el.style.display = isHidden ? 'block' : 'none';
                btn.style.background = isHidden ? '#2a7a2a' : '#333';
                btn.style.color = isHidden ? '#fff' : '#aaa';
                btn.style.borderColor = isHidden ? '#4caf50' : '#555';
            });
            bar.appendChild(btn);
            return btn;
        }

        // ── Download button ───────────────────────────────────────────────
        let ele = document.createElement('button');
        ele.textContent = 'Download';
        ele.setAttribute("id", downloadBtnAffMnsId);
        ele.onclick = function () { init(); };
        ele.style.cssText = [
            'position:fixed', 'top:40px', 'left:0', 'z-index:' + Z,
            'display:none', 'color:white', 'background:black',
            'font-size:40px', 'height:80px', 'cursor:pointer',
            'border:none', 'padding:0 16px'
        ].join(';');
        document.body.appendChild(ele);
        makeToggleBtn('DL', downloadBtnAffMnsId);

        // ── Clear button ──────────────────────────────────────────────────
        let ele1 = document.createElement('button');
        ele1.textContent = 'Clear';
        ele1.setAttribute("id", clearBtnAffMnsId);
        ele1.onclick = function () { clearLocalStorage(); };
        ele1.style.cssText = [
            'position:fixed', 'top:130px', 'left:0', 'z-index:' + Z,
            'display:none', 'color:white', 'background:black',
            'font-size:40px', 'height:80px', 'cursor:pointer',
            'border:none', 'padding:0 16px'
        ].join(';');
        document.body.appendChild(ele1);
        makeToggleBtn('CLR', clearBtnAffMnsId);

        // ── Ad status board ───────────────────────────────────────────────
        let ele2 = document.createElement('div');
        ele2.setAttribute("id", adStatusBoardId);
        ele2.style.cssText = [
            'position:fixed', 'top:220px', 'left:10px', 'z-index:' + Z,
            'display:none', 'color:black', 'background:white',
            'font-size:14px', 'height:250px', 'width:250px',
            'overflow:auto', 'border:1px solid black'
        ].join(';');
        document.body.appendChild(ele2);
        makeToggleBtn('STATUS', adStatusBoardId);

        // ── Kill button ───────────────────────────────────────────────────
        let ele3 = document.createElement('button');
        ele3.textContent = 'maxReqReached_killme';
        ele3.setAttribute("id", sendSignalManualBtnAffMnsId);
        ele3.onclick = function () { manulTriggerSendSignalToNodeJS(); };
        ele3.style.cssText = [
            'position:fixed', 'top:480px', 'left:10px', 'z-index:' + Z,
            'display:none', 'color:white', 'background:black',
            'font-size:16px', 'height:60px', 'cursor:pointer',
            'border:none', 'padding:0 16px'
        ].join(';');
        document.body.appendChild(ele3);
        makeToggleBtn('KILL', sendSignalManualBtnAffMnsId);

        // ── PID container ─────────────────────────────────────────────────
        let ele4 = document.createElement('div');
        ele4.setAttribute("id", pidContainerAffMsnId);
        ele4.style.cssText = [
            'position:fixed', 'bottom:10px', 'left:10px', 'z-index:' + Z,
            'display:none', 'width:200px', 'height:100px',
            'background:white', 'border:1px solid black',
            'border-radius:8px', 'box-shadow:0 4px 8px rgba(0,0,0,0.3)'
        ].join(';');
        let ele4Inner = document.createElement('div');
        ele4Inner.style.cssText = 'padding:10px;font-size:14px;color:black';
        ele4Inner.textContent = 'Bottom Left Box';
        ele4.appendChild(ele4Inner);
        document.body.appendChild(ele4);
        makeToggleBtn('PID', pidContainerAffMsnId);
    }


    // Structured fallback when HTML has no GPT ad-unit and no usable creative comment.
    // Index Exchange prebid bids set creative_id to 0 and put the CRID on external_creative_id.
    function buildCreativeLabelFromAd(ad) {
        if (!ad) {
            return null;
        }
        let creativeId = null;
        if (ad.creative_id != null && String(ad.creative_id) !== "0" && String(ad.creative_id) !== "") {
            creativeId = ad.creative_id;
        } else if (ad.external_creative_id != null && String(ad.external_creative_id) !== "0" && String(ad.external_creative_id) !== "") {
            creativeId = ad.external_creative_id;
        }
        if (creativeId == null) {
            return null;
        }
        let member = ad.buyer_member_id != null ? ad.buyer_member_id : "unknown";
        return `Creative ${creativeId} served by Member ${member} via AppNexus`;
    }

    function parseContent(content) {
        let adunit = [];
        let adunit_f = [];

        if (!content || typeof content !== 'string') {
            return {
                "adunit": adunit,
                "adunit_f": adunit_f
            };
        }

        // Step 1: all ad-unit extractors (fall through when empty — do not short-circuit on "defineSlot" alone)
        if (content.includes('defineSlot')) {
            // option 1: literal defineSlot / __TAG__
            adunit = extractAdUnitsFromDefineSlot(content);
            // option 2: NETWORK_CODE + AD_UNIT_PREFIX (when defineSlot uses C.adUnit)
            if (adunit.length === 0) {
                adunit = extractAdUnitsFromNetworkCodePrefix(content);
            }
            // option 3: Outlook strips <script> from innerHTML; raw-string defineSlot split (v11)
            if (adunit.length === 0) {
                adunit = extractAdUnitsFromRawDefineSlotText(content);
            }
        } else if (content.includes('NETWORK_CODE') && content.includes('AD_UNIT_PREFIX')) {
            adunit = extractAdUnitsFromNetworkCodePrefix(content);
        }

        // Step 2: creative HTML comments when no ad-unit path was found
        if (adunit.length === 0) {
            adunit_f = extractAdUnitsFromCreativeComments(content);
        }

        return {
            "adunit": adunit,
            "adunit_f": adunit_f
        };
    }

    // option 3: v11 raw-string fallback — split content on defineSlot( without going through the DOM
    function collectDefineSlotsFromString(str) {
        let adunit = [];
        let parts = str.split('defineSlot(');
        for (let j = 1; j < parts.length; j++) {
            if (parts[j].length > 0) {
                let b = splitFromSecondOccurrence(parts[j], ',');
                if (Array.isArray(b) & b.length > 0) {
                    adunit.push(b[0]);
                }
            }
        }
        return adunit;
    }

    function extractDefineSlotsFromText(content) {
        if (!content.includes('defineSlot')) {
            return [];
        }
        return collectDefineSlotsFromString(content);
    }

    function extractAdUnitsFromRawDefineSlotText(content) {
        let raw = extractDefineSlotsFromText(content);
        let adunit = [];
        for (let i = 0; i < raw.length; i++) {
            if (looksLikeAdUnitPath(raw[i])) {
                adunit.push(normalizeAdUnitPath(raw[i]));
            }
        }
        return adunit;
    }

    // option 2: var NETWORK_CODE = '/7879...'; var AD_UNIT_PREFIX = 'MSN_...';
    // joined as NETWORK_CODE + '/' + AD_UNIT_PREFIX when defineSlot(C.adUnit, ...)
    function extractAdUnitsFromNetworkCodePrefix(content) {
        let adunit = [];
        if (!content || typeof content !== 'string') {
            return adunit;
        }
        if (!content.includes('NETWORK_CODE') || !content.includes('AD_UNIT_PREFIX')) {
            return adunit;
        }

        let networkPatterns = [
            /NETWORK_CODE\s*=\s*\\+'(\/[^'\\]+)\\+'/,
            /NETWORK_CODE\s*=\s*\\+"(\/[^"\\]+)\\+"/,
            /NETWORK_CODE\s*=\s*'(\/[^']+)'/,
            /NETWORK_CODE\s*=\s*"(\/[^"]+)"/
        ];
        let prefixPatterns = [
            /AD_UNIT_PREFIX\s*=\s*\\+'([^'\\]+)\\+'/,
            /AD_UNIT_PREFIX\s*=\s*\\+"([^"\\]+)\\+"/,
            /AD_UNIT_PREFIX\s*=\s*'([^']+)'/,
            /AD_UNIT_PREFIX\s*=\s*"([^"]+)"/
        ];

        let networkCode = null;
        let adUnitPrefix = null;

        for (let i = 0; i < networkPatterns.length; i++) {
            let match = content.match(networkPatterns[i]);
            if (match && match[1]) {
                networkCode = match[1];
                break;
            }
        }
        for (let i = 0; i < prefixPatterns.length; i++) {
            let match = content.match(prefixPatterns[i]);
            if (match && match[1]) {
                adUnitPrefix = match[1];
                break;
            }
        }

        if (!networkCode || !adUnitPrefix) {
            return adunit;
        }

        let combined = networkCode.replace(/\/$/, '') + '/' + adUnitPrefix.replace(/^\//, '');
        if (looksLikeAdUnitPath(combined)) {
            adunit.push(normalizeAdUnitPath(combined));
        }
        return adunit;
    }

    // PATH B: HTML comments like "ix creative 48819417 served via AppNexus Prebid Server"
    function extractAdUnitsFromCreativeComments(content) {
        let adunit_f = [];
        let parts = content.split('<!--');
        if (!Array.isArray(parts) || parts.length === 0) {
            return adunit_f;
        }

        for (let i = 1; i < parts.length; i++) {
            let commentBody = parts[i].split('-->')[0];
            if (commentBody && (commentBody.includes('creative') || commentBody.includes('Creative'))) {
                adunit_f.push(commentBody);
            }
        }
        return adunit_f;
    }

    // PATH A: GPT defineSlot — supports literal ad units and var __TAG__ = "/network/.../name"
    function extractAdUnitsFromDefineSlot(content) {
        let adunit = [];
        let ele = document.createElement('html');
        ele.innerHTML = content;
        let scripts = ele.getElementsByTagName('script');

        for (let i = 0; i < scripts.length; i++) {
            let scriptText = scripts[i].innerHTML || '';
            if (!scriptText.includes('defineSlot')) {
                continue;
            }

            let defineSlotParts = scriptText.split('defineSlot(');
            for (let j = 1; j < defineSlotParts.length; j++) {
                if (!defineSlotParts[j].length) {
                    continue;
                }

                let extracted = splitFromSecondOccurrence(defineSlotParts[j], ',');
                if (!Array.isArray(extracted) || extracted.length === 0) {
                    continue;
                }

                let candidate = extracted[0];

                // e.g. defineSlot("', __TAG__, '", [[...]]) — resolve the variable
                if (!looksLikeAdUnitPath(candidate)) {
                    let resolved = resolveDefineSlotTagVariable(scriptText)
                        || resolveDefineSlotTagVariable(content);
                    if (resolved) {
                        candidate = resolved;
                    }
                }

                if (looksLikeAdUnitPath(candidate)) {
                    adunit.push(normalizeAdUnitPath(candidate));
                }
            }
        }

        // Fallback when defineSlot only references __TAG__ and script parsing missed it
        if (adunit.length === 0) {
            let resolved = resolveDefineSlotTagVariable(content);
            if (resolved) {
                adunit.push(normalizeAdUnitPath(resolved));
            }
        }

        return adunit;
    }

    function cleanExtractedAdUnit(value) {
        return String(value)
            .replace(/\\+/g, '')
            .replace(/^[\s'"]+|[\s'"]+$/g, '')
            .trim();
    }

    function looksLikeAdUnitPath(value) {
        if (!value || typeof value !== 'string') {
            return false;
        }
        // GPT paths look like: /78792240,22569761985/MSN_US_... or /42115163/...
        return /^\/\d+/.test(cleanExtractedAdUnit(value));
    }

    function normalizeAdUnitPath(value) {
        // No wrapping quotes — those break CSV columns when rows are joined with commas
        return cleanExtractedAdUnit(value);
    }

    // Resolves: var __TAG__ = "/42115163,22569761985/IP_MSN_msn.com_300x250_US_Aug2024";
    function resolveDefineSlotTagVariable(text) {
        if (!text || typeof text !== 'string') {
            return null;
        }

        let patterns = [
            /(?:var\s+)?__TAG__\s*=\s*\\+"(\/[^"\\]+)\\+"/,
            /(?:var\s+)?__TAG__\s*=\s*"(\/[^"]+)"/,
            /(?:var\s+)?__TAG__\s*=\s*\\+'(\/[^'\\]+)\\+'/,
            /(?:var\s+)?__TAG__\s*=\s*'(\/[^']+)'/
        ];

        for (let i = 0; i < patterns.length; i++) {
            let match = text.match(patterns[i]);
            if (match && match[1] && looksLikeAdUnitPath(match[1])) {
                return match[1];
            }
        }
        return null;
    }


    function genFileName(fileName, extension) {
        const currentURL = window.location.href;
        const hostname = new URL(currentURL).hostname;
        let today = new Date();
        let datetext = today.getHours() + "-" + today.getMinutes() + "-" + today.getSeconds();
        const year = today.getFullYear();
        const month = String(today.getMonth() + 1).padStart(2, '0'); // Month is zero-based
        const day = String(today.getDate()).padStart(2, '0');
        const ff = `${year}-${month}-${day}-${datetext}`;
        let fName = hostname + '-' + fileName + '-' + ff + '.' + extension;

        if (localStorage.getItem('btUserCountry') && "string" === typeof localStorage.getItem('btUserCountry')) {
            fName = localStorage.getItem('btUserCountry') + '-' + fName;
        }
        return fName;
    }


    function getReadableDateTime(timestamp) {
        const date = new Date(Number(timestamp));

        const months = [
            'Jan', 'Feb', 'Mar', 'Apr',
            'May', 'Jun', 'Jul', 'Aug',
            'Sep', 'Oct', 'Nov', 'Dec'
        ];

        const day = date.getDate();
        const month = months[date.getMonth()];
        const year = date.getFullYear().toString().slice(2);
        const hours = date.getHours();
        const minutes = date.getMinutes();

        const daySuffix = (day) => {
            if (day >= 11 && day <= 13) {
                return 'th';
            }
            const lastDigit = day % 10;
            switch (lastDigit) {
                case 1:
                    return 'st';
                case 2:
                    return 'nd';
                case 3:
                    return 'rd';
                default:
                    return 'th';
            }
        };

        const formattedDateTime = `${day}${daySuffix(day)} ${month} ${year} ${hours}:${minutes}`;
        return formattedDateTime;
    }


    function updateCurrentLocation() {
        if (!window.__affMnsLocation) {
            if (location.href) {
                window.__affMnsLocation = true;
                let sessionId = getSesstionId();
                let updateDataFlag = false;
                let sData = {};
                let localStorageKey = "__affMnsLocation";
                if (!localStorage.getItem(localStorageKey)) {
                    sData[[sessionId]] = location.href;
                    updateDataFlag = true;
                } else {
                    let __dd = JSON.parse(localStorage.getItem(localStorageKey));
                    if (!__dd.hasOwnProperty(sessionId)) {
                        __dd[[sessionId]] = location.href;
                        sData = __dd;
                        updateDataFlag = true;
                    }
                }
                if (updateDataFlag) {
                    localStorage.setItem(localStorageKey, JSON.stringify(sData));
                }
            }
        }
    }


    function checkIfAffOrArkonHasCame(from, data) {
        logger("checkIfAffOrArkonHasCame called from, data : ", from, data);

        if (data && data.d && data.d.data && data.d.data.tags && Array.isArray(data.d.data.tags) && data.d.data.tags.length > 0) {
            const tags = data.d.data.tags;
            allAdsCount++;
            for (let i = 0; i < tags.length; i++) {
                const tag = tags[i];
                tagsCount++;
                if (tag && tag.ads && Array.isArray(tag.ads) && tag.ads.length > 0) {
                    if (tag.ads && tag.ads.length > 0) {
                        const ads = tag.ads;
                        for (let j = 0; j < ads.length; j++) {
                            const ad = ads[j];
                            if (ad.buyer_member_id && buyerMemberIds.includes(ad.buyer_member_id)) {
                                if (ad.rtb && ad.rtb.banner && ad.rtb.banner.content) {
                                    const bannerCreative = ad.rtb.banner.content;
                                    if (bannerCreative.includes(d1NetworkAdUnit)) {
                                        affinityAdsCount++;
                                    }
                                    if (bannerCreative.includes(theirNetwork_One) || bannerCreative.includes(theirNetwork_Two)) {
                                        arConAdsCount++;
                                    }
                                }
                                console.log("checkIfAffOrArkonHasCame buyer_member_id : ", ad.buyer_member_id);
                            }
                        }
                    }
                }
            }
        }

        const msg = "allAdsCount : " + allAdsCount + " & affinityAdsCount : " + affinityAdsCount + " & arConAdsCount : " + arConAdsCount + " & tagsCount : " + tagsCount;
        updateAdStatusBoard(msg);

        if (!isHomePageChecked) {
            isHomePageChecked = true;
            const isHome = isHomePage();
            if (!isHome) {
                allAdsMaxCount = allAdsMaxCountForArticlePage
            }
        }


        if (allAdsCount > allAdsMaxCount) {
            const msg = "exiting as allAdsCount > allAdsMaxCount : " + allAdsCount;
            updateAdStatusBoard(msg);
            keepListening = false;
            clickBtnById(downloadBtnAffMnsId);
            clickBtnById(clearBtnAffMnsId);

            setTimeout(function () {
                sendSignalToNodeJS(communicationObj.maxReqReached_killme, {
                    allAdsCount: allAdsCount,
                    affinityAdsCount: affinityAdsCount,
                    arConAdsCount: arConAdsCount
                });
            }, 2000);
        }

        if (affinityAdsCount > affinityAdsMaxCount && arConAdsCount > arConAdsMaxCount) {
            const msg = "exiting as affinityAdsCount > affinityAdsMaxCount && arConAdsCount > arConAdsMaxCount : " + affinityAdsCount + " & " + arConAdsCount;
            updateAdStatusBoard(msg);
            keepListening = false;
            clickBtnById(downloadBtnAffMnsId);
            clickBtnById(clearBtnAffMnsId);
            setTimeout(function () {
                sendSignalToNodeJS(communicationObj.work_done_killme, {
                    allAdsCount: allAdsCount,
                    affinityAdsCount: affinityAdsCount,
                    arConAdsCount: arConAdsCount
                });
            }, 2000);
        }
    }


    function clickBtnById(id) {
        if (document.getElementById(id)) {
            const btn = document.getElementById(id);
            btn.click();
        }
    }

    function updateAdStatusBoard(msg) {
        if (document.getElementById(adStatusBoardId)) {
            const board = document.getElementById(adStatusBoardId);
            const p = document.createElement('p');
            p.style.fontSize = "12px";
            p.innerText = msg;
            board.appendChild(p);
            board.scrollTop = board.scrollHeight;
            logger(communicationObj.ad_status_board_updated, msg);
        }
    }

    function isHomePage() {
        try {
            const currentUrl = window.location.href;
            const url = new URL(currentUrl);
            const pathname = url.pathname.replace(/^\/+|\/+$/g, '');

            if (pathname === '') {
                return true;
            }

            const pathSegments = pathname.split('/').filter(segment => segment !== '');

            if (pathSegments.length === 1) {
                const localePattern = /^[a-z]{2}(-[a-z]{2})?$/i;
                return localePattern.test(pathSegments[0]);
            }

            return false;

        } catch (error) {
            logger('Error in isHomePage:', error);
            return false;
        }
    }

    function isUSA() {
        // Original always returned false here (code after the return was unreachable)
        return false;
    }
    //================================== Utility functions ==================================================


    //================================== MAIN function ==================================================
    function main() {
        console.log(communicationObj.userscript_injected);
        const isHome = isHomePage();
        console.log("isHome : ", isHome);

        listenOnTopLevelMessage();
        overRideXhr();

        overRideFetch();

        triggerInit();
    }

    main();
    //================================== MAIN function ==================================================

})();